## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `ad36c835b5bb82aa82fb6b04239afadb700ecc94`. Review base, resolved live with
`resolve-review-base.sh` (main/origin): `e9969629ae50210b261f3af1202f6ef19dc6a4d8`. Diff: 37 files, all under
`helio-mcp/` or this change dir. No backend, frontend, migration or UI files.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/helio-mcp-request-timeout/HEL-1163`.
- **Gates, run fresh by me in the worktree:**
  - `npx jest --maxWorkers=3 helio-mcp`: `Test Suites: 87 passed, 87 total` / `Tests: 908 passed, 908 total`, exit 0.
  - `npm run typecheck` (helio-mcp): exit 0.
  - `npx eslint --max-warnings=0` on every changed helio-mcp `.ts` file: exit 0.
  - `npx prettier --check` on the changed helio-mcp files and the change-dir markdown: all formatted.
- **AC1 (a fetch that never resolves fails with a timeout `HelioApiError` within the limit):**
  `httpClient.ts` `attemptOnce` races fetch and body read against an abort promise driven by `deps.startTimer`, and
  aborts the controller whose signal goes to fetch. Tests: `httpClient.timeout.test.ts` "request timeout" group
  (injected manual timer, so nothing waits in real time). Live probe against a stalled TCP listener (it accepts and never
  answers), using the real default deps and `requestTimeoutSeconds: 1`: `stall: 1003 ms HelioTimeoutError true 0 "Timed out after 1s waiting for the Helio backend to answer GET /api/dashboards"`.
  The base URL is not in the message. A stalled body after 200 headers: `stallbody: 1002 ms HelioTimeoutError`.
- **AC2 (an empty 200 resolves `undefined`, an HTML 200 fails typed):** `text()`, then `trim() === ""` returns
  `undefined`; otherwise `JSON.parse`, and on failure a `HelioApiError(status, url, ...)` without the body echoed.
  Live probe: `empty: undefined`;
  `html: HelioApiError true 200 http://127.0.0.1:<port>/html "200 OK: the Helio backend answered with a body that is not JSON (content-type: text/html)"`.
- **AC3 (401 and retried 429 bodies released):** 401 calls `response.body?.cancel()` without awaiting it and swallows
  errors. A 429 body is read by `readErrorBody` before `continue`. Tests in "discarded bodies" cover a cancel that never
  settles and one that rejects. Live probe: a 401 with a 100 KB body gives `HelioAuthError` with no hang.
- **Owner rulings:** `parseApiTimeoutSeconds` accepts `/^\d+$/` from 1 to 300, defaults to 30, and is used by both
  `loadConfig` and `loadHttpConfig`. `MODEL_ROUTE_TIMEOUT_SECONDS = 120` is applied as
  `max(configured, floor)` only on `askDashboard` and `proposePatchSet` (`helioApi.ts`). `httpApp.ts` passes
  `apiTimeoutSeconds` into the per-request client, pinned by `httpApp.timeout.test.ts`. The invocation signal reaches
  fetch: the live probe cancel at 300 ms gave `cancel: 302 ms HelioApiError "tool invocation cancelled while waiting for the Helio backend"`.
  design.md (lines 90-92) states that the MCP client's own 60 s limit still cuts off the 120 s routes.
- **Backend-unreachable text matches main byte for byte:** I compared `git show e9969629a:helio-mcp/src/httpClient.ts`
  L283-291 with HEAD L453-461 (leading whitespace stripped, because indentation moved into `attemptOnce`). Result:
  `IDENTICAL`. Live probe: `"Could not reach the Helio backend at http://127.0.0.1:1. Is it running? (fetch failed)"`.
  A fetch that rejects because of our own abort maps to the timeout or cancel error, not this one (the abort error is
  checked first in the catch).
- **No new "credential":** `git diff e9969629a...HEAD -- helio-mcp/src | grep -i '^[+-].*credential'` found nothing (exit 1).
- **README:** the stdio and HTTP config tables each gain a `HELIO_API_TIMEOUT_SECONDS` row (1 to 300, default 30,
  ask and refinements at least 120).
- **No real-time waits in tests:** `httpClient.timeout.test.ts` uses an injected timer and fetch, and `flush` is
  `setImmediate`. It contains no `setTimeout`, fake timers or real sleeps. `httpApp.timeout.test.ts` only raises the jest
  timeout for its in-process HTTP harness, and does not wait on the timeout itself.
- **No leaked timers or listeners:** `finally` runs `clearTimer()` and `removeEventListener` on every path. The default
  timer is `unref()`'d. Mutations A and B below show the tests catch a leak of either. The live probe process, which had a
  30 s timer armed during the cancel case, exited at about 2.5 s total.
- **Red evidence:** `red-run.txt` runs the committed tests against the base implementation: 4 suites fail to compile on
  the new API, plus a behavioural red in `httpClient.test.ts`. `red-run-note.txt` discloses that the cycle-1 red commit was
  refused by the pre-commit hook and not bypassed, which C12 allows. The per-test behavioural red is carried by
  `mutation-results.txt` (M1-M9, all killed).
- **My own mutations (independent sample):** I ran them on a scratch copy of `helio-mcp/src` under
  `.concertino/scratch/HEL-1163/skmut`, so the worktree was not modified. Each run covered the full
  `httpClient.timeout.test.ts` and `httpClient.test.ts` (60 tests, baseline 60/60 green). Output is in
  `.concertino/scratch/HEL-1163/sk-mutations.txt`:
  - A `clearTimer()` removed: 3 failed
  - B `removeEventListener` removed: 1 failed
  - C abort error not preferred in the fetch catch: 5 failed
  - D `trim()` dropped from the empty-body check: 1 failed
  - E `controller.abort()` removed: 2 failed
  - F 401 `body.cancel()` removed: 1 failed
  - G fetch not raced against the abort: 4 failed

  Every mutant was killed.
- **Deliberate behaviour change:** the HEL-1381 already-aborted test was rewritten so that a cancelled invocation now
  sends zero fetches. design.md D5 explains it: a cancelled invocation may be a write and must not send. I judge it
  justified. The stub migration (adding `text()`) is planned as a contract change in D6a. No assertion changed beyond D5.

### Verdict: CONFIRM

### Non-blocking notes

- `postMultipart` (CSV upload) now also has the 30 s per-attempt limit, and that window covers sending the request
  body. A large upload over a slow link, or a slow server-side inference, can now fail where it used to succeed. This
  follows the owner's ruling (30 s for ordinary requests), and `HELIO_API_TIMEOUT_SECONDS` is the escape hatch, but
  design.md's Risks section names only `run_pipeline`. Consider a follow-up to name uploads in the risks or the README,
  or to give uploads the model-route floor.
- `run_pipeline`'s synchronous run longer than 30 s now fails client-side, while the run continues on the server. The
  design names this risk, but the README tool docs do not mention it.
- D2 says to check "`attempt.signal.aborted` and its recorded reason"; the code uses a local `abortError` variable.
  The behaviour is equivalent and covered by mutation C.
