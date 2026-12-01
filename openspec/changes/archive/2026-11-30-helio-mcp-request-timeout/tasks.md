## Standing Constraints

- [C1] Timeout: 30 s ordinary; ask and refinements a fixed 120 s, never less than the configured value (owner ruling).
- [C2] `HELIO_API_TIMEOUT_SECONDS`: integer 1..300, default 30, read by loadConfig and loadHttpConfig, invalid refused at load, documented in both README config tables (owner ruling).
- [C3] The tool invocation abort signal is passed to fetch and aborts an in-flight request (owner ruling).
- [C4] Red first: failing tests committed (as .txt evidence) before implementation; each new behaviour mutation-proven; full helio-mcp spec files run.
- [C5] The backend-unreachable error text (httpClient.ts ~L287) stays byte-identical; no base URL in new messages; the word "credential" never appears in new helio-mcp/src text.

### helio-mcp

- [x] 1.1 Add `parseApiTimeoutSeconds` to config.ts; `HelioConfig.requestTimeoutSeconds`; `loadConfig` sets it
- [x] 1.2 `HttpConfig.apiTimeoutSeconds` via the same parser in httpConfig.ts; httpApp.ts passes it to `HelioHttpClient`
- [x] 1.3 httpClient.ts: `startTimer` dep, `HelioRequestInit.signal`, per-attempt controller racing fetch and body reads (D1)
- [x] 1.4 `HelioTimeoutError` and cancellation error; map our own abort before the unreachable throw (D2, D5)
- [x] 1.5 `post` options `{ minTimeoutSeconds }`; `MODEL_ROUTE_TIMEOUT_SECONDS = 120`; askDashboard/proposePatchSet use it (D4)
- [x] 1.6 Success body via `text()`: empty → undefined, non-JSON → `HelioApiError` with status/URL (D6)
- [x] 1.7 Cancel the 401 body before throwing (D7)
- [x] 1.8 README: add `HELIO_API_TIMEOUT_SECONDS` to the stdio and HTTP config tables

### Tests

- [x] 2.0 Stub migration (D6a): add a consistent `text()` to every `json`-only Response stub (re-grep first), and bring `src/testing/mcpFetchHarness.ts` text() to the same formula (undefined body -> ""); no assertion changes; own commit
- [x] 2.0a Rewrite the pinned HEL-1381 "already-aborted signal" test to expect zero fetches and the cancellation HelioApiError (D5); listener-balance test unmodified
- [x] 2.1 Red run first: write all tests below, run full httpClient/config/httpConfig/helioApi spec files, commit the red output as .txt
- [x] 2.2 Never-resolving fetch rejects with `HelioTimeoutError` exactly when the injected timer fires at the configured limit, not before
- [x] 2.3 Stalled body read after 200 headers times out the same way; timer is cleared on success (no leaked timer)
- [x] 2.4 Fetch receives a signal; it is aborted on timeout; message names seconds and has no base URL
- [x] 2.5 Invocation cancel during a stalled fetch aborts the fetch signal and rejects with the cancellation error; pre-aborted signal never fetches
- [x] 2.6 ask/refinements use 120 s; configured 200 s wins over 120 s; ordinary routes use the configured value
- [x] 2.7 Empty 200 resolves undefined; `<html>` 200 rejects `HelioApiError` with status 200 and the URL, not SyntaxError
- [x] 2.8 401 body stream cancelled; retried 429 body fully read before the retry
- [x] 2.9 Config: default 30, valid values, invalid 0/301/1.5/-1/abc refused in both loaders with the variable named
- [x] 2.10 Mutation-prove each test group (revert each fix in turn, see it go red); record the mutation results
- [x] 2.11 Unreachable-error text unchanged (existing tests still pass); full helio-mcp jest, lint, typecheck green
