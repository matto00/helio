## Context

Every REST request is issued by `RestRequestIssuer.issuePage`/`issueTest` (HEL-1903): HEL-879 egress guard, then the
paging same-origin check, then a pinned `singleRequest`; a non-2xx becomes `HTTP <code>: <prefix>` via
`RestResponseReads.errorText` (HEL-1877 bounded read). `RestPagedFetch` (HEL-1013) loops pages with `maxRequests`
(default 20, max 100), a 120 s deadline timer and the HEL-1901 page-one probe; any page `Left` fails the whole fetch as
`Page N: ...`. The unpaged run read (`fetch(config, maxRows, ...)`, no `pagination`) shares `fetch(config, ctx)` with
source preview. Config is JSONB: `RestApiConfig`, `RestApiConfigPayload.toDomain`, `ProposalRestApiConfig` (HEL-1900).

## Goals / Non-Goals

Goals: bounded, jittered, non-blocking 429 retry on the engine read; opt-in 503 retry and per-read throttle; curated
body-free errors; every non-retried status byte-identical. Non-goals: proposal.md.
## Decisions

### D1. Config: one optional `rateLimit` object
`RestApiConfig.rateLimit: Option[RestRateLimit] = None`; payload carries the raw `JsValue`, parsed totally like
`RestPagination.parse` (`Left` naming the field; any key other than the four below is `rateLimit.<k> is not accepted`):

| key | type / bounds | default when absent |
|---|---|---|
| `maxRetries` | integer 0..10 | 3 (0 = no retry: today's behaviour exactly) |
| `maxWaitSeconds` | integer 1..120 | 60: total waited across one request's retries |
| `retryOn503` | boolean | false |
| `minIntervalMs` | integer 0..60000 | 0 (no throttle) |

Absent `rateLimit` = the defaults, so every existing source retries 429 (AC: "as today for non-429 responses").
`toJson` echoes only written keys (as `RestPagination`); an interval, not requests/second, keeps validation integral.

### D2. Which reads retry and throttle (interaction b)

Only the engine read: `fetch(config, maxRows, ...)` paged and unpaged. Its callers are every real run, dry run,
auto-run and scheduled run, AND three synchronous engine-path routes, named here and accepted as retrying (CR2):
the source sample route (`SourceSampleService`, run-identical by HEL-1628) and `PipelineRunPreview.previewStep` /
`previewOutputs` (and its source-level arm), which call `backend.execute` on the same engine as real runs. Excluding
them would need a per-call flag through `PipelineExecutionBackend` -> engine -> driver for a cosmetic gain: on 429 they
fail today, and with retry they either succeed or fail within `maxWaitSeconds` (default 60). The cost is the same one
HEL-1013 accepted for paging: the HTTP request may hit Pekko's 20 s request timeout while the read finishes in the
background. A test pins the step-preview request count on 429. Create, infer,
`POST /api/sources/infer|test`, preview (`fetch(config, ctx)`), connection tests, the HEL-1638 propose-time dry run and
the ephemeral bare-URL paths never retry or throttle: they are synchronous user requests already charged to the
per-user source-fetch limiter, a retry would hold the request past Pekko's 20 s request timeout, and the user can
simply retry. Their 429 text stays `HTTP 429: <prefix>`. `rateLimit` on infer/test requests is validated (`400`) and
then dropped, like `pagination` (HEL-1013 D8).

### D3. Mechanism: a retrying wrapper around the one issuer

`issuePage` gains a `retryable: Int => Boolean` parameter (default `_ => false`: unchanged). When the status is
retryable it discards the entity unread and returns a distinct outcome carrying the code and `Retry-After` header; no
body is read, so no body can reach a message. A new `RestRetry` (pure policy + delay maths) and a wrapper in the driver
call `issuePage` once per attempt, so the egress guard, same-origin check and address pinning run before EVERY attempt
(interaction d). `fetchFirstPage` for interactive callers keeps the default predicate. The wrapper is the `issue`
function the driver passes to `RestPagedFetch`, so pages and the HEL-1901 probe share it (the probe's failure is
already advisory/inconclusive). A POST body is a strict entity and is resent unchanged.

### D4. Delay for attempt k (k = 1..maxRetries)

`maxRetries: 0` makes the `retryable` predicate false, so the 429 body is read as today (byte-identical text).

- `Retry-After` delta-seconds (digits only) or IMF-fixdate/RFC 850/asctime HTTP-date (`now` from the injected clock;
  a past date is 0): `delay = retryAfter + jitter[0, 500 ms)`. Parsed into a saturating `Long` of millis, so a huge
  value never overflows (interaction c).
- Absent or unparseable: equal-jitter exponential: `c = min(30 s, 1 s * 2^(k-1))`, `delay = c/2 + jitter[0, c/2)`.
- Clamp on the PRE-jitter value, never sleep past a bound: if `waitedSoFar + base > maxWaitSeconds` (base = the
  `Retry-After` value, or for backoff the full step `c`, stricter than the `c/2` floor the delay can take; a throttle remainder larger than the allowance also fails now), or (paged) `base >= time left`, the request fails NOW with no sleep (a hostile
  `Retry-After: 99999999` fails at once). Jitter is then capped to the remaining allowance (both bounds), so the
  boundary outcome never depends on the random draw.
- Jitter source and clock are injected (`RestRetryTiming(nowMillis, sleep, jitter)`); live `sleep` is
  `org.apache.pekko.pattern.after` on the system scheduler, never `Thread.sleep` (interaction e). In tests the fake
  `sleep` advances the fake `now`.

### D5. Curated messages (no body, no URL)
- Exhausted: `HTTP 429: still rate limited after 3 retries` / `HTTP 503: still unavailable after 3 retries`.
- Wait refused: `HTTP 429: the API asked to wait 3600 s, more than the 60 s retry wait allows` (or `... more than the
  40 s left in the paging time budget`); without `Retry-After` the computed backoff is named the same way.
- A non-retryable status after some retries keeps its existing text. Paged reads keep the `Page N: ` prefix.
- Each retry logs WARN with status, attempt, delay and the source-free reason only: the URI is never logged because
  the auth query parameter may be in it (HEL-311). An unparseable `Retry-After` is logged as "unparseable" without the
  raw header value.

### D6. HEL-1013 interactions (interaction a; CR1, CR3)

- A retry is a re-issue of the same page: it does NOT count against `maxRequests`, which bounds distinct pages
  (`Pagination did not finish within maxRequests` keeps meaning pages). Total HTTP requests stay bounded by the deadline
  and by `maxRequests * (1 + maxRetries)`.
- How the wrapper learns the time left: the paged read's deadline moves onto the injected clock. `RestPagedFetch` gains
  an optional `nowMillis: () => Long` (default `System.currentTimeMillis`) and computes `deadlineAt = now + totalTimeout`;
  `overdue` is `hit || now >= deadlineAt`, and `bodyTimeout` derives from it. The `issue` function signature gains a
  fourth argument `timeLeft: () => Option[FiniteDuration]` (`None` = no deadline; the unpaged run read passes `None`).
  The real deadline timer (`startTimer` seam) stays as the backstop for real time. With a fake clock, fake sleeps
  advance `now`, so accumulated waits exhaust the budget in a test (M6 goes red).
- The wrapper re-checks `timeLeft` (and the `hit` flag, surfaced through it as `Some(0)`) after EVERY wait and before
  EVERY attempt (page, retry, probe). Overdue -> no request is sent and it returns the existing budget error text, so
  the base requirement "No page request SHALL be started after the deadline" holds for retries too.
- Retry and throttle waits use the same fail-fast clamp: a wait `>= timeLeft` fails at once without sleeping.
- The unpaged run read has no 120 s deadline; it is bounded by `maxWaitSeconds` plus per-attempt timeouts.

### D7. Throttle
Within one read, the start of every attempt (page, retry, probe) is at least `minIntervalMs` after the previous
attempt's start, measured on the injected clock; the wait before an attempt is `max(retry delay, throttle remainder)`.
State lives in the wrapper instance built per read, so it is not shared across runs or sources. A throttle wait is
subject to the D6 fail-fast clamp (a `minIntervalMs` up to 60 000 can cross the deadline: it fails with the budget
error, never sleeps past it). The first request is never delayed.

### D8. Surfaces carrying `rateLimit`

`RestApiConfigPayload.toDomain` AND the hand-built bare-`url` create in `SourceService.validateRestCreate`
(`SourceService.scala` ~156-176, which validates `pagination` and builds `RestApiConfig` itself; CR4) both validate
and carry `rateLimit`; `DataSourceConfigCodec`'s `jsonFormat12` becomes `jsonFormat13`.
`schemas/sources/data-source.schema.json` and `schemas/pipelines/create-pipeline-request.schema.json` (a
`RestRateLimit` def beside `RestPagination`, `additionalProperties: false`), `schemas/pipelines/pipeline-proposal.schema.json`
and `ProposalRestApiConfig` + `toRestApiConfigPayload` + a `rateLimitProblem` beside `paginationProblem` (else a
proposal-authored source silently drops it, the HEL-1900 class), the assistant tool schema text, `DataSourceConfigCodec`
round-trip, helio-mcp `restDataSourceSchema.ts` (`.strict()` object), its three forwarding sites (`tools/write.ts`,
`helioApi.ts`, `tools/pipelinesHandlers.ts`), `types.ts` and the REST tool description. No frontend change.

## Risks / Trade-offs
- [Existing sources start retrying 429] → bounded by 3 retries / 60 s; `maxRetries: 0` restores today exactly.
- [Sample route may exceed Pekko's 20 s request timeout while waiting] → same accepted trade-off as HEL-1013's paging.
- [Retrying a non-idempotent POST] → 429 means "not processed"; 503 retry is opt-in and documented as such.
- [Throttle is per read] → concurrent runs are not coordinated (tool description says so); logic in `RestRetry.scala`.

## Migration Plan
None: JSONB config. Rollback drops the code; a stored `rateLimit` key is then ignored by the old decoder (spray's
`jsonFormatN` reads by field; task 1.2 verifies it with a decode test before the PR claims it).

## Test plan (red first; mutations each shown red)

Stub HTTP server + injected `RestRetryTiming` (recorded sleeps, fixed jitter, settable clock); no real waiting.
1. 429 `Retry-After: 2` then 200: rows returned, one sleep of 2 s + jitter, two requests (paged page-2 and unpaged).
2. HTTP-date `Retry-After`; unparseable header falls back to backoff; recorded delays are jittered and grow.
3. Exhaustion: always-429 gives exactly `1 + maxRetries` requests and the D5 text; the stub's body text is absent.
4. Clamp: `Retry-After: 99999999` fails with no sleep; three pages each `Retry-After: 50` under a 120 s budget: page 3
   fails fast naming the time left, no recorded sleep >= time left; `Retry-After: 60` with `maxWaitSeconds: 60` and
   fixed jitter retries (boundary pinned); the `startTimer` deadline fires during a recorded wait -> zero further
   requests reach the stub; a throttle wait crossing the deadline fails with the budget error.
5. Guard per attempt: the second resolution is blocked, the retry is refused with the guard's exact text.
6. 503 terminal by default (one request, today's text); retried with `retryOn503: true`; 500/404 never retried.
7. `maxRetries: 0`: byte-identical `HTTP 429: <prefix>`; unconfigured non-429 responses byte-identical.
8. Throttle: `minIntervalMs: 500` over 4 pages records start gaps >= 500 ms on the mocked clock; first not delayed.
9. Interactive single-request paths (create, infer, preview, test) make exactly one request on 429 with today's text;
   the step preview (engine path) retries and its request count is pinned.
10. `maxRequests` unaffected by retries; codec round-trip and an old decoder ignoring the key; every invalid
    `rateLimit` is `400` (connectorId and url create, infer, pipeline root, proposal); the persisted config keeps
    `rateLimit` for connectorId and url creates, direct and proposal-applied; helio-mcp zod + forwarding seam tests. Mutations: M1 no retry, M2 ignore `Retry-After`, M3 no clamp, M4
    guard hoisted out of the loop, M5 throttle off, M6 deadline ignored, M7 503 always retried, M8 body in message,
    M9 interactive path retries, M10 an MCP forward dropped.

## Planner Notes
Self-approved: defaults (3 / 60 s / 503 off / no throttle), field names, probe sharing the wrapper, sample retrying.
