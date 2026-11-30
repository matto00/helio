## Context

`helio-mcp/src/httpClient.ts` `dispatch` (main e9969629a) calls `this.deps.fetchImpl(url, init)` with no signal (L281)
and returns `await response.json()` for any non-204 2xx (L346). HEL-1349/HEL-1381 bound only 429 sleeps: the
invocation signal from `runWithRateLimitScope` (wired in `server.ts` via `findSignal(cbArgs)`) reaches
`sleepUnlessAborted`, never fetch. `readErrorBody` already reads every non-2xx body except 401 (thrown at L293 first).
Deps are injectable (`HelioHttpClientDeps`: `fetchImpl`, `sleep`, `warn`), which the tests use.

Owner rulings (Planning escalation, 2026-11-30): (1) 30 s for ordinary requests, a fixed 120 s for ask and refinements,
never less than the configured value; (2) `HELIO_API_TIMEOUT_SECONDS`, integer 1..300, default 30, read by both
loaders, refused at load when invalid, documented in the README config tables; (3) pass the invocation signal to fetch.

## Goals / Non-Goals

**Goals:** bound each attempt in time with a typed error; abort in-flight requests on invocation cancel; typed results
for empty/non-JSON 2xx; release discarded bodies; tests use injected fetch/sleep/timer, nothing waits in real time.

**Non-Goals:** the backend-unreachable error text (L287, HEL-1904); the 429 wait budget; the OAuth module fetches.

## Decisions

**D1. Timeout is per attempt and covers fetch plus body read.** Each loop iteration of `dispatch` creates an
`AbortController` (`attempt`), starts a timer via a new dep `startTimer(ms, onFire): () => void` (default:
`setTimeout(...).unref()`, returning a `clearTimeout` closure; tests inject a manual timer), and passes
`attempt.signal` to `fetchImpl` through a new optional `HelioRequestInit.signal`. The fetch, `readErrorBody` and the
success-body read all race an "aborted" promise, so a fake fetch that ignores its signal still ends. The timer is
cleared and listeners removed in `finally` on every path. 429 sleeps are outside the attempt window. Alternative
rejected: one timeout over the whole request including retries (it would mix with the wait budget and make a timed-out
request indistinguishable from an exhausted rate limit). `AbortSignal.timeout` rejected: not injectable.

**D2. Errors.** New `HelioTimeoutError extends HelioApiError` (status 0, `url`, `timeoutSeconds`); message:
`Timed out after <N>s waiting for the Helio backend to answer <METHOD> <path>` where path is the URL's pathname only,
never the base URL (it may carry userinfo; HEL-1904). Invocation cancel: `HelioApiError(0, url, "tool invocation
cancelled while waiting for the Helio backend")`. A real fetch rejecting because of our own abort must map to these,
not to the backend-unreachable error: `dispatch` checks `attempt.signal.aborted` and its recorded reason before falling
through to the existing L284 throw, whose text stays byte-identical.

**D3. Configuration.** `config.ts` exports `parseApiTimeoutSeconds(env)` (empty/unset → 30; else `/^\d+$/` and 1..300,
else `HELIO_API_TIMEOUT_SECONDS must be an integer from 1 to 300.`). `HelioConfig` gains optional
`requestTimeoutSeconds` (message format identical to `httpConfig.ts` `intInRange`; absent → 30, so hand-built configs in scripts/tests still compile); `loadConfig` sets it.
`HttpConfig` gains `apiTimeoutSeconds` from the same parser; `httpApp.ts` passes it into the per-request
`HelioHttpClient`. The README stdio and HTTP tables each gain a row. `CLAUDE.md` lists no helio-mcp vars: unchanged.

**D4. Model-backed routes.** `post` gains an optional trailing `options?: { minTimeoutSeconds?: number }`; effective
timeout = `max(configured, minTimeoutSeconds)`. `helioApi.ts` `askDashboard` and `proposePatchSet` pass
`MODEL_ROUTE_TIMEOUT_SECONDS = 120` (exported constant). No other call site changes.

**D5. Invocation cancel aborts the fetch.** The attempt controller listens to `budget.signal` (the scope's) and aborts
with a "cancelled" reason. An already-aborted signal fails before fetch with the cancellation error: a cancelled
invocation must not send a request (it may be a write). This deliberately changes one pinned HEL-1381 test,
`httpClient.test.ts` "an already-aborted signal does not start a wait or re-send" (L395-405), which today expects one
fetch, a 429 and `HelioRateLimitError` with the cancelled note. After this change it asserts zero fetches and the
cancellation `HelioApiError` (not `HelioRateLimitError`). The HEL-1381 spec scenario "Cancelled invocation stops
waiting" (abort during a 429 wait) is unchanged and its test stays as is. The per-attempt listener is removed in
`finally` on every path, so the listener-balance test (L407-419, `remove` count equals `add` count on the invocation
signal) keeps passing unmodified. If the timer and the invocation abort both fire before the race settles, the first
recorded abort reason wins (the controller's `abort(reason)` is idempotent; its first reason is read back).

**D6. Success body.** Read with `response.text()`; if `text.trim() === ""` return `undefined`; else `JSON.parse`; a
parse failure throws `HelioApiError(status, url, "<status> <statusText>: the Helio backend answered with a body that
is not JSON (content-type: <ct or none>)")`. The body text is never echoed (an HTML proxy page is noise and may be
large). 204 keeps its early return without reading. Non-2xx bodies keep `readErrorBody`'s `json()` (unchanged).
Alternatives rejected: `json()` plus catching `SyntaxError` cannot tell an empty body from an HTML one; a
`content-length: 0` check is unreliable (chunked responses carry none).

**D6a. Planned test-stub migration (a contract change, not a fixture fix).** Because a 2xx body is now read with
`text()`, every hand-built `Response` stub that models only `json()` must also model `text()`, consistently:
`text: async () => (body === undefined ? "" : JSON.stringify(body))`. Files (from `grep -rln "json: async"`; the
shared `src/testing/mcpFetchHarness.ts` already has `text`): `src/httpClient.test.ts`,
`src/httpClient.originGuard.test.ts`, `src/helioApi.test.ts`, `src/helioApi.createConnector.test.ts`,
`src/helioApi.contextAnalyze.test.ts`, `src/helioApi.insight.test.ts`, `src/helioApi.outputHistory.test.ts`,
`src/hel865ConciseModes.test.ts`, `src/rateLimitSeam.test.ts`, `src/rateLimitContextSeam.test.ts`,
`src/contextBudgetFixture.ts`, `src/tools/formProposalSeam.test.ts`, `src/tools/layoutPreconditionSeam.test.ts`,
`scripts/rateLimitedContextRepro.ts`. The executor re-runs the grep at execution time and migrates any stub it finds;
no assertion in these files changes, only the stub shape. Committed as its own commit, separate from behaviour.

**D7. Discarded bodies.** 401: `response.body?.cancel()` best-effort before throwing `HelioAuthError`, NOT awaited
(`void ...cancel().catch(() => {})`), so a cancel that never settles cannot hang the 401 path. Retried 429: already consumed by `readErrorBody` before `continue`; a test pins it.

## Interaction with the 429 wait budget and the MCP client's timeout

- One attempt takes at most T (30 s, or 120 s on the two model routes). 429 sleeps total at most 30 s per invocation
  (`RATE_LIMIT_WAIT_BUDGET_MS`, unchanged), and are not counted against T. Attempts are capped at 6.
- Outside a tool invocation (scripts, e2e) a request is now bounded: at most 6 x T + 30 s, where before it was unbounded.
- Inside a tool invocation, a single stalled ordinary request fails with `HelioTimeoutError` at 30 s, before the MCP
  TypeScript SDK client's default 60 s request timeout, so the caller sees a typed `isError` result instead of -32001.
- When the client's own clock fires first (several sequential slow requests, or a 429 wait plus a slow attempt), the
  SDK client sends `notifications/cancelled` (verified in the installed SDK, `shared/protocol.js` `cancel`), the server
  aborts the invocation signal, and D5 now aborts the in-flight fetch instead of letting it run on.
- **The MCP client's own 60 s limit still cuts off the 120 s routes for clients that keep it.** A client using the SDK
  default sees -32001 at 60 s for an ask/refinement that takes longer; the 120 s value only helps clients that raise
  their timeout or reset it on progress. On cancellation the backend request is aborted (D5).

## Risks / Trade-offs

- A legitimately slow ordinary route (> 30 s) now fails where it used to succeed for clients with long timeouts; the
  env var is the escape hatch. Model routes have the 120 s floor. The most visible case is `run_pipeline` ->
  `POST /api/pipelines/:id/run`, which the README documents as synchronous ("run to completion"): agent scripts such
  as helio-news call it outside a scope, unbounded today; a run longer than 30 s now fails with `HelioTimeoutError`
  (the run itself continues server-side) unless `HELIO_API_TIMEOUT_SECONDS` is raised.
- Aborting an in-flight write on cancel/timeout does not roll back a backend write that already committed; same as a
  client-side -32001 today, the result is unknown to the caller. The timeout message says the backend did not answer in time ("Timed out after <N>s waiting for the Helio backend to answer ..."), never "nothing changed".
- `CredentialSurfaceEnumerationSpec` greps `helio-mcp/src` for that word: new code and comments avoid it.

## Planner Notes

- Self-approved: per-attempt (not per-request) scope; `HelioTimeoutError` subclass with status 0; no body echo;
  pathname-only in the timeout message; optional `requestTimeoutSeconds` on `HelioConfig`; `post` options object.
- No migration (latest V149 untouched). No overlap with HEL-1900/HEL-1898 files.
