## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD e9969629ae50210b261f3af1202f6ef19dc6a4d8 (change dir is uncommitted/untracked).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/helio-mcp-request-timeout/HEL-1163`.
- Premises against `helio-mcp/src/httpClient.ts`:
  - `fetchImpl(url, init)` with no signal at L281; unguarded `response.json()` at L346; 204 early return at L345. Confirmed.
  - 401 thrown at L293-295 before any body read; every other non-2xx body read once by `readErrorBody` (L297, L411-417, `response.json()`, which reads to completion). So the 429 half of AC3 is already met; the 401 half is not. Confirmed.
  - Backend-unreachable text at L284-290 (`Could not reach the Helio backend at ${this.baseUrl}...`); D2 leaves it byte-identical and maps our own abort before it. Sound.
  - `HelioHttpClientDeps` = `fetchImpl`, `sleep`, `warn`; adding `startTimer` is consistent with the existing seam style.
- `config.ts`: `HelioConfig {baseUrl, pat, authErrorHint?}`; `loadConfig` returns `{baseUrl, pat}`. Optional `requestTimeoutSeconds` keeps the hand-built configs (e.g. `httpClient.test.ts:27`) compiling. Sound.
- `httpConfig.ts`: an `intInRange` helper already emits `${name} must be an integer from ${min} to ${max}.` with `/^\d+$/`; D3's parser message matches that format. `httpApp.ts:213-219` builds a per-request `HelioHttpClient` from `config.apiBaseUrl`, so D3's wiring point exists.
- `helioApi.ts`: the only two model-route call sites are `askDashboard` (`/api/dashboards/:id/ask`, L1328-1330) and `proposePatchSet` (`/api/refinements`, L1137). D4 matches the owner ruling.
- `server.ts` L34-57: `scopeHandlers` wraps each tool and resource callback in `runWithRateLimitScope(findSignal(cbArgs), ...)`, and HTTP mode goes through the same `createServer`. D5's `budget.signal` source exists in both transports.
- Installed SDK 1.32.2 (`node_modules/@modelcontextprotocol/sdk/dist/esm/shared/protocol.js`): `DEFAULT_REQUEST_TIMEOUT_MSEC = 60000` (L8); on timeout or abort, `cancel` sends `notifications/cancelled` (L698-713); the server side aborts the handler's controller on that notification (L178) and on close (L263-264). The design's interaction section is accurate, and the required statement is present verbatim: "The MCP client's own 60 s limit still cuts off the 120 s routes for clients that keep it."
- Owner rulings: 30 s / fixed 120 s floor via `max(configured, 120)`, the 1..300 default-30 variable in both loaders refused at load, both README tables (stdio L43-46, HTTP L124-134 exist), and the signal passed to fetch are all implemented by D1-D5 and tasks 1.1-1.8. Testability: an injected `startTimer` plus fakes that ignore the signal (raced) means no test waits in real time. Promise.race subscribes to every input, so a late rejection from an aborted fetch is not an unhandled rejection.
- AC coverage: AC1 -> 2.2/2.3/2.4; AC2 -> 2.7; AC3 -> 2.8. No AC is left uncovered and there is no scope drift beyond the owner rulings.

### Verdict: REFUTE

Two concrete contradictions with the existing test suite. Neither the design nor the tasks address them. Both would force the executor to change existing tests or fixtures unplanned, mid-execution, which the gates treat as a defect symptom. They are cheap to settle now.

### Change Requests

1. **D6 (`response.text()`) breaks every `Response` stub that only has `json()`, and no task plans the migration.**
   - The stubs return `{status, statusText, ok, headers, json: async () => body}` with no `text`. Examples: `httpClient.test.ts:30-37` "only the fields `dispatch` actually reads", and `helioApi.test.ts:21`.
   - Files with a `json`-only stub (`grep -rln "json: async"`; only `src/testing/mcpFetchHarness.ts` already has `text`):
     - `src/httpClient.test.ts`
     - `src/httpClient.originGuard.test.ts`
     - `src/helioApi.test.ts`
     - `src/helioApi.createConnector.test.ts`
     - `src/helioApi.contextAnalyze.test.ts`
     - `src/helioApi.insight.test.ts`
     - `src/helioApi.outputHistory.test.ts`
     - `src/hel865ConciseModes.test.ts`
     - `src/rateLimitSeam.test.ts`
     - `src/rateLimitContextSeam.test.ts`
     - `src/contextBudgetFixture.ts`
     - `src/tools/formProposalSeam.test.ts`
     - `src/tools/layoutPreconditionSeam.test.ts`
     - `scripts/rateLimitedContextRepro.ts`
   - With D6 as written, every 2xx through these stubs throws `TypeError: response.text is not a function`. Task 2.11 ("full helio-mcp jest green") cannot pass without editing all of them.
   - Required: D6 and tasks must state the stub migration explicitly. Name each file, say why (the success body is now read as text, so every stub must model `text()` consistently with `json()`, e.g. `text: async () => body === undefined ? "" : JSON.stringify(body)`), and make it a numbered task separate from the behaviour tests. That way the evaluator and final skeptic can tell a planned contract change from a fixture edited to make tests pass. Alternatively, choose and justify a different body-read strategy that leaves the stubs valid.
2. **D5 "an already-aborted signal fails before fetch" (and task 2.5 "pre-aborted signal never fetches") contradicts a pinned HEL-1381 test.**
   - `src/httpClient.test.ts:395-405` "an already-aborted signal does not start a wait or re-send" expects `HelioRateLimitError` and `calls` length **1**: one fetch is made, the 429 arrives, then the cancelled note.
   - Under D5 that request would never fetch and would fail with the new cancellation `HelioApiError` instead.
   - Required: the design must say which behaviour wins. Either (a) state that this existing test is deliberately rewritten, with what it asserts after the change (no fetch, cancellation `HelioApiError`, not `HelioRateLimitError`) and why, and list it in the tasks; or (b) drop the pre-fetch short-circuit so the existing test keeps passing unmodified.
   - Also confirm that the listener-balance test at `httpClient.test.ts:407-419` (`remove` count equals `add` count on the invocation signal) is expected to keep passing with D5's per-attempt listener. The test spies on the same `controller.signal`, so every per-attempt add must have its matching remove.

### Non-blocking notes

- Risks lists "a legitimately slow ordinary route (> 30 s) now fails" only in general terms. The most obvious such route is `run_pipeline` -> `POST /api/pipelines/:id/run`, which the README (L249) documents as synchronous, "run to completion". Agent scripts such as helio-news call it outside a scope, where it is unbounded today. Name it explicitly in Risks so the behaviour change is visible. This is not a challenge to the owner's 30 s ruling.
- D7: if `response.body?.cancel()` is awaited, keep it inside the attempt race, or do not await it, so a cancel that never settles cannot hang the 401 path.
- D2: say which error wins when the timer and the invocation abort both fire before the race settles (e.g. the first recorded abort reason), so the test for that case has a single expected outcome.
- D3 could reuse the `intInRange` message format verbatim; the planned message already matches it.
