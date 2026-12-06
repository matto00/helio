## Context

See proposal.md (Why). `ApiRoutesTree.routes` wraps the whole route tree in `handleRejections(corsRejectionHandler) { cors(corsSettings) { handleExceptions { handleRejections { ... } } } }`. Every `Retry-After` emitter found on the base branch is reached inside that `cors(...)` scope (driver claim that some 429 is produced by a rejection handler outside `cors` was checked: the only handler outside it is `corsRejectionHandler`, which answers a disallowed origin with `403` and no `Retry-After`; this must still be proven per path by tests, not by this reading):

| Path | Emitter | Status |
| --- | --- | --- |
| General `/api` limiter | `RateLimitDirective.rateLimit` (ApiRoutesTree:106) | 429 |
| Per-route limiters: source fetch, draft preview, product events, insight refresh | same `RateLimitDirective`, own instances | 429 |
| Pipeline-run guard (rate window and concurrency cap) | `ServiceError.TooManyRequests` -> `ServiceResponse.completeError` | 429 |
| Draft-preview busy (in-flight gate) | `DraftPreviewRoutes` `respondWithHeader(Retry-After(1))` | 429 |
| Source read busy (HEL-1964) | `ServiceError.ServiceUnavailable` -> `ServiceResponse.completeError` | 503 |
| Login lockout (HEL-499) | `LoginThrottle` -> `ServiceError.TooManyRequests` -> `ServiceResponse` | 429 |
| CSV upload gate | `CsvUploadDirectives` | 429 |
| Propose-time source-fetch budget | `SourceFetchBudget.charge` -> `ServiceError.TooManyRequests` -> `ServiceResponse` | 429 |

The executor re-derives this table from the tree (grep `Retry-After`, `ServiceError.TooManyRequests(` and `ServiceError.ServiceUnavailable(` in `backend/src/main/scala`; `DraftSaveService` maps those errors to a body field `retryAfterSeconds` of a draft save, not a header, so it is not a header emitter) before writing tests; any emitter missing here is added to the test plan.

### Client response-header audit (ticket scope item 2)

Every response header the web client reads (grep of `headers.get`, `headers[`, `response.headers` in `frontend/src`, non-test):

| Reader | Header | CORS status after this change |
| --- | --- | --- |
| `features/pipelines/services/runToUpdate.ts:53` (axios) | `retry-after` | exposed by this change (was unreadable cross-origin) |
| `features/pipelines/services/draftPreviewClient.ts:111` (fetch) | `Retry-After` | exposed by this change (was unreadable cross-origin) |
| `features/panels/services/pipelineRunFanout.ts:281` (fetch) | `Content-Type` | CORS-safelisted, no change needed |
| `features/pipelines/hooks/usePipelineRunEvents.ts:216` (fetch) | `Content-Type` | CORS-safelisted, no change needed |

`useDraftPreviewTransport.ts` only references `Retry-After` in a comment; it reads it through `draftPreviewClient`. No other response header is read, so `Retry-After` is the only header to expose. The executor re-runs the grep and updates this table if the tree differs.

## Goals / Non-Goals

**Goals:** expose `Retry-After`; prove it per refusal path through the assembled route tree; prove origins/methods unchanged.

**Non-Goals:** any change to allowed origins, methods, request headers or credentials; any frontend change (the login client keeps reading the wait from the body; switching it to the header is not in this ticket); editing `services/auth/*` (HEL-1989), including the now-stale comment at `LoginThrottle.scala:92` ("a cross-origin browser cannot read Retry-After") which is reported in the PR instead.

## Decisions

**D1. One settings change: `.withExposedHeaders(Seq("Retry-After"))` on `corsSettings`.** pekko-http-cors adds `Access-Control-Expose-Headers` to every actual response for an allowed origin, so one line covers every path inside the `cors` scope. Alternative rejected: per-route `respondWithHeader(Access-Control-Expose-Headers)` at each emitter; it duplicates the header logic, misses future emitters, and conflicts with the cors directive's own header.

**D2. Tests go through the assembled `ApiRoutes(...).routes` tree, with an allowed `Origin` header, one test per path.** The thing that can break is a path ending up outside the `cors` scope, which only the assembled tree shows; a test that wraps a single route in its own `cors(...)` would pass vacuously and is forbidden. Each test asserts the status (429/503), that `Retry-After` is present, that `Access-Control-Allow-Origin` is the allowed origin, and that `Access-Control-Expose-Headers` lists `Retry-After` (case-insensitive token match). Each test also proves ITS OWN emitter answered: it asserts the path's distinguishing body `message` (`Draft preview rate limit exceeded`, `Draft preview busy`, `Insight refresh rate limit exceeded`, the pipeline-run rate and concurrency messages, the login lockout message, the CSV upload busy message, the `Source "...": <busy message>` 503, the propose-time `Source fetch rate limit exceeded: ...`). Rows 1, 2 and 5 share `Rate limit exceeded`, so they use a count discriminator instead: the general budget seen by that test's `ApiRoutes` and principal is strictly larger than the per-route budget, a non-429 answers request N = per-route budget, and the 429 arrives at exactly N + 1. Row 1's small `rateLimitConfig` lives on its own `ApiRoutes` instance, never the one other rows use (per-test instances, or a general budget no other row can reach). Row 6's failure message names `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW` if no 429 arrives within the bound. No new production seam is added for tests: no new constructor parameter, env read or accessor, and no widening of any production member's visibility (e.g. `ApiRoutes.core` stays `private`). Per path, the seam to use (rows checked against the tree by the design-gate skeptic in rounds 1-2; rows 4 and 11 revised after round 2 found the `private[api]` gate accessors unreachable through `ApiRoutes`):

| # | Path | How it is driven through the assembled tree |
| --- | --- | --- |
| 1 | General `/api` limiter | `rateLimitConfig` with a small per-window budget; authenticated requests until 429. |
| 2 | Source-fetch limiter | `pipelineRunGuardConfig.sourceFetchRateLimitPerWindow` small; a source preview/sample route until 429. |
| 3 | Draft-preview rate limit | `draftPreviewConfig` small rate budget; `POST /api/pipelines/:id/draft-preview` until 429. |
| 4 | Draft-preview busy | `draftPreviewConfig` with `maxInFlightPerPrincipal = 1`; one request held open through the existing `draftPreviewAfterNode` hook (precedent: `DraftPreviewAbortSpec.scala:22,61` on `TwoUserRlsApiFixture`'s assembled `ApiRoutes`), then a second request from the same principal gets 429 `Retry-After: 1`. |
| 5 | Product-events limiter | `productTelemetryConfig.rateLimitPerWindow` small; `POST /api/events` until 429. |
| 6 | Insight refresh limiter | NO constructor seam (`ApiRoutesCoreWiring.scala:173`, env `INSIGHT_REFRESH_RATE_LIMIT_PER_WINDOW`, default 6). Bounded loop: POST `/api/outputs/:id/insight/refresh` (the limiter runs before the service, so any output id works) up to N attempts (N well above 6, e.g. 50) and assert a 429 arrives within it; never assume the value 6. |
| 7 | Pipeline-run guard, rate window | pass a REAL `PipelineRunGuardRepository` as `pipelineRunGuardRepo` (its `null` default skips the guard entirely, `ApiRoutes.scala:135-141`) plus a small `pipelineRunGuardConfig` rate budget; run requests until 429. |
| 8 | Pipeline-run guard, concurrency cap | same real repository, `maxConcurrent` small; non-terminal `pipeline_runs` rows for the owner seeded through the existing repository (the test states the method used), then a real run gets 429. |
| 9 | Source read busy 503 (HEL-1964) | the existing `connector` seam: `ApiRoutes(connector = new RestApiConnectorDriver(..., largeReadGate = new LargeReadGate(permits = 1, acquireTimeout = <short>)))`, hold the permit, hit a route that reads a REST source with `maxResponseBytes` above the default (the run route or `GET /api/data-sources/:id/sample`), assert 503 + `Retry-After` + ACEH. Model: `backend/src/test/scala/com/helio/api/routes/pipelines/SourceReadLimitRunRouteSpec.scala:39-50`; the REST fetch reaches a local test server through the existing `dataSourceUrlResolveHost`/`dataSourceUrlIsBlocked` (or connector egress) test seams, as that spec does; the test names which route it uses. No stubbed-service fallback. |
| 10 | Login lockout (HEL-499) | `loginThrottleConfig` small + `loginThrottleClock`; failed `POST /api/auth/login` until 429. No edit to `services/auth/*`. |
| 11 | CSV upload gate | NO constructor seam (`ApiRoutesCoreWiring.scala:73`, `CsvUploadGate.maxConcurrentFromEnv()` reads `CSV_UPLOAD_MAX_CONCURRENT`, default 2) and NO accessor (`ApiRoutes.scala:194` holds the wiring as `private val core`). Hold the permits with multipart CSV requests whose `HttpEntity.Chunked` body never completes, invoked asynchronously through the assembled tree via `Route.toFunction` (precedent: `CsvUploadLimitsRoutesSpec.scala:328-373`, on a bare route there), opening held requests until one answers 429 within a fixed upper bound (never hard-assume 2), and completing/cancelling every held body in `finally`. If this is unworkable, the executor STOPS and raises an `ESCALATION` naming the options instead of writing a weaker test or widening any visibility. |
| 12 | Propose-time source-fetch budget (`SourceFetchBudget.charge`, reached from `PipelineRootDryRun` via the pipeline proposal / patch-set preview routes) | small `pipelineRunGuardConfig.sourceFetchRateLimitPerWindow`; a proposal carrying an inline `rest_api` root (e.g. `POST /api/pipelines/validate-proposal`; the test names the route) until 429, on its own `ApiRoutes` instance or principal so row 2's count discriminator stays exact; assert the `Source fetch rate limit exceeded: this proposal needs a live fetch...` message. |

The executor re-derives the emitter list from the tree; any emitter not covered by a row above is added as a further row before the red run.

**D3. An invariants test pins origins and methods.** It asserts `corsSettings.allowedOrigins`/`allowedMethods` behaviour unchanged: a preflight from the allowed origin answers the same `Access-Control-Allow-Methods` set as today (GET, POST, PUT, PATCH, DELETE, HEAD, OPTIONS) and still answers `Access-Control-Allow-Credentials: true` and a disallowed origin still gets `403` with neither `Access-Control-Allow-Origin` nor `Access-Control-Expose-Headers`. This test is green before and after the change (a guard, labelled as such) and is failable by mutating the methods list.

**D4. Red first.** The per-path tests are written and run against today's settings before D1, the red run committed as a `.txt` under the change directory's evidence or `.concertino/runs/HEL-1990/evidence/`; then D1; then green; then a mutation (remove `Retry-After` from the exposed list) shown red again and reverted.

**D5. File layout.** Model the shared fixture on (or reuse) `TwoUserRlsApiFixture`, which already assembles `ApiRoutes` with a real `pipelineRunGuardRepo` and the overridable configs. New tests go in a new spec file (e.g. `ApiRoutesCorsExposeHeadersSpec.scala`), not in `ApiRoutesCorsErrorHandlingSpec.scala`. If it would pass ~400 lines, split by path family (rate limiters vs service-error paths) into two files with a shared fixture trait.

## Risks / Trade-offs

- [A future emitter outside the `cors` scope] -> the per-path tests cover today's emitters; the spec requirement names the rule.
- [Exposing a header leaks information] -> `Retry-After` is a public retry hint already sent to same-origin callers; nothing else is exposed.
- [Shared embedded Postgres per spec is slow] -> one fixture per spec file; tests keep to the minimum requests per path.

## Migration Plan

Deploys with the backend; no data change. Rollback is reverting the one settings line.
