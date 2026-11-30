## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD e9969629ae50210b261f3af1202f6ef19dc6a4d8. The change dir is untracked (`git status`: `?? openspec/changes/helio-mcp-request-timeout/`).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/helio-mcp-request-timeout/HEL-1163`.

**Round-1 CR1 (stub migration): resolved.**
- D6a and task 2.0 name the migration explicitly, give one consistent formula, state that no assertion changes, and put it in its own commit.
- I re-ran `grep -rln "json: async"` over `helio-mcp/` (excluding node_modules and dist). It returns exactly the 14 files D6a lists plus `src/testing/mcpFetchHarness.ts`, which already has `text`.
- A broader grep (`json: () =>`, `json() {`, other `json:` shapes) found no other `Response`-shaped stub. The hits in `scripts/verifyFixtures.ts` and `scripts/layoutPreconditionSeam.ts` are unrelated local result objects.
- The three non-`=> body` stubs (`rateLimitSeam.test.ts:29`, `helioApi.contextAnalyze.test.ts:17`, `httpClient.originGuard.test.ts:20`) return constant objects, so the formula applies unchanged.

**Round-1 CR2 (pre-aborted signal): resolved.**
- D5 picks the short-circuit and names the rewrite of the pinned test.
- I read that test at `httpClient.test.ts:395-405`: today it expects `HelioRateLimitError`, `slept == []` and `calls` length 1. Task 2.0a now expects zero fetches and the cancellation `HelioApiError`.
- The sibling test "an abort during a wait" (`httpClient.test.ts:376-393`) is unaffected. The fetch stub resolves at once and the abort happens after `setImmediate`, which is after the attempt window has settled and the 429 sleep has started, so it still yields `HelioRateLimitError` with the cancelled note.
- The listener-balance test (`httpClient.test.ts:407-419`) still balances, provided the per-attempt `addEventListener` on the invocation signal is paired with `removeEventListener` in `finally`. D5 states this.

**Round-1 non-blocking notes: all addressed in design.md.**
- `run_pipeline` is named in Risks.
- The D7 cancel is not awaited.
- D2/D5 say the first recorded abort reason wins.
- D3 reuses the `intInRange` message format.

**Premises re-checked against `helio-mcp/src/httpClient.ts`:**
- `fetchImpl(url, init)` is called with no signal.
- 401 is thrown before any body read.
- `readErrorBody` reads every other non-2xx body with `json()`.
- Non-204 2xx goes through an unguarded `response.json()`.
- The backend-unreachable text is `Could not reach the Helio backend at ${this.baseUrl}...`; D2 leaves it byte-identical.
- `HelioRequestInit` has no `signal` today; D1 adds it as optional.
- `defaultDeps.fetchImpl` forwards `init` to the global `fetch`, so the signal reaches the real fetch, and through it the body stream.

**Wiring points exist:**
- `config.ts` `loadConfig` returns `{baseUrl, pat}`. `config.test.ts` and `httpConfig.test.ts` assert single fields only (no whole-object `toEqual`), so adding the new field breaks nothing.
- `httpApp.ts:213-219` builds the per-request `HelioHttpClient` from `config.apiBaseUrl`.
- `httpConfig.ts:65-72` `intInRange` uses the planned message format.
- The README stdio table (around L46) and HTTP table (around L128-132) exist.

**Model routes:**
- `helioApi.ts` `askDashboard` (`/ask`, L1328-1335) and `proposePatchSet` (`/api/refinements`, L1137) are the two call sites D4 changes.
- No test asserts `http.post` call arity for either. `refinementHandlers.test.ts` stubs `HelioApi`, not the HTTP client, and `helioApi.insight.test.ts` asserts method, URL and body through `fetchImpl`. A trailing `options` argument therefore breaks no existing assertion.

**Installed SDK, verified directly:**
- `@modelcontextprotocol/sdk` is 1.32.2.
- `shared/protocol.js` L8 has `DEFAULT_REQUEST_TIMEOUT_MSEC = 60000`.
- L705 sends `notifications/cancelled`.
- L179 aborts the handler controller on cancel, and L264 aborts on close.
- `server.ts` `scopeHandlers`/`findSignal` binds that signal into `runWithRateLimitScope` for tools and resources in both transports.
- The design's interaction section is accurate, and it carries the owner-required statement verbatim: "The MCP client's own 60 s limit still cuts off the 120 s routes for clients that keep it."

**Fake-timer seam tests stay compatible:**
- `rateLimitSeam.test.ts` uses `jest.useFakeTimers()` with the default `startTimer`.
- Every fake fetch there settles in 0 s or 5 s, well under 30 s, so the per-attempt timers are cleared before they could fire. Advancing the clock 65 s or 90 s cannot trip a timeout.

**Testability:**
- The injected `startTimer(ms, onFire)` lets a test assert `ms` (30000, 120000, or 200000 when configured above 120) and fire it manually.
- Fakes that ignore the signal are ended by the race.
- Stalled-body, 401 `body.cancel` spy and 429 `json` spy are all expressible with plain stubs. Nothing waits in real time.

**Owner rulings implemented, not re-litigated:**
- 30 s ordinary; `max(configured, 120)` on ask and refinements.
- `HELIO_API_TIMEOUT_SECONDS`, an integer 1..300 defaulting to 30, read by both loaders, refused at load when invalid, and added to both README tables.
- The invocation signal is passed to fetch.
- The 60 s statement is present.

**AC coverage, no scope drift:**
- AC1: tasks 2.2-2.4.
- AC2: task 2.7.
- AC3: task 2.8.
- The spec delta has a scenario for each requirement.

### Verdict: CONFIRM

### Non-blocking notes

- `src/testing/mcpFetchHarness.ts:37` has `text: async () => JSON.stringify(body)`. For `body === undefined`, that returns the value `undefined`, not a string, so D6's `text.trim()` would throw a `TypeError`. No current harness user returns an undefined body on a non-204 2xx; I grepped the five importers. Still, bring the harness to D6a's formula (`body === undefined ? "" : JSON.stringify(body)`) in the same stub-migration commit so all stubs model `text()` the same way.
- Risks says the messages say "did not answer", but D2's timeout message reads "Timed out after <N>s waiting for the Helio backend to answer ...". Both are fine; make the prose match the actual string.
- The tasks.md section heading "### Backend" covers helio-mcp code, not the Scala backend. This is cosmetic.
- If `HELIO_API_TIMEOUT_SECONDS` should be settable on the hosted connector, `infra/deploy-mcp.sh` would need it. The default of 30 makes this unnecessary now, and C8 forbids an MCP deploy, so it is out of scope.
