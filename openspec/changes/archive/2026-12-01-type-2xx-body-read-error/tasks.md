## 1. Red first

- [x] 1.1 Write `helio-mcp/src/httpClient.bodyRead.test.ts` (real `node:http` server: reset mid-body via `resetAndDestroy`, early close via `socket.end()`, userinfo no-leak, own-timeout and own-cancel regressions); run from the repo root, each test red on its own assertion (not a compile failure: land the bare class first or assert on `HelioApiError`/`status`/`name`); in the reset and early-close tests assert the message names the path and not the origin (the userinfo-fake test asserts FORBIDDEN needles on both `err.url` and `err.message`, not "no origin"); userinfo test reuses `userinfoRedaction.test.ts` fixtures and FORBIDDEN needles; record the red run as `.txt` (the pre-commit hook refuses a red commit, so it landed as `evidence/red-run.txt` in the same commit as the fix)
## 2. Implementation

- [x] 2.1 Add `HelioBodyReadError extends HelioApiError` in `helio-mcp/src/httpClient.ts` (status, masked url, message naming status, method, path and cause text)
- [x] 2.2 Map a non-own-abort rejection of the 2xx `response.text()` read to it in `attemptOnce`, own-abort check first, no retry; verify the new suite is green and the existing helio-mcp suites stay green

## 3. Proof

- [x] 3.1 Run the four mutations from design.md ((a) drop mapping; (b) remove the own-abort check from BOTH inner and outer catch; (c1) full url instead of path; (c2) no-op `scrubUrlUserinfo`/`maskUrlUserinfo` in requestUrl.ts; (c2') no-op `scrubUrlUserinfo` alone -> message assertion red) and record each red, then restore
- [x] 3.2 Run lint/typecheck/format for helio-mcp and confirm no new occurrence of the word "credential" under `helio-mcp/src`
