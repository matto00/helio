## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 426eb9ce7ef274336b4f5a69aa6e79184e6df502 against a base resolved live with `resolve-review-base.sh`: d3c82435a0902f3c4b1f7769c095b63aaad15ab3. The branch has two commits: fb0515a8d (red tests, hook bypass called out in the subject) and 426eb9ce7 (the fix).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/redact-mcp-base-url-userinfo/HEL-1904`.
- **AC1, startup line**: `index.ts:46` prints `maskUrlUserinfo(config.baseUrl)`.
- **AC1, "Could not reach" error**: `httpClient.ts:470` uses `displayBaseUrl`, which is masked once in the constructor. The cause text is scrubbed by the `HelioApiError` constructor (`httpClient.ts:66-67`). Scheme, host, port and path stay visible: `maskUrlUserinfo` rebuilds the URL from `protocol//***@host pathname search hash`.
- **Planning additions** (the `err.url` field on every subclass, every tool handler's `for ${err.url}`, and the 429 warn line): all are covered by the constructor chokepoint and by `httpClient.ts:398`.
- **Print sites I swept myself**: `http.ts`, `httpApp.ts` (HTTP mode builds a `HelioHttpClient` with `apiBaseUrl`, so it gets the same masking), `oauth/patCheck.ts` (its catch returns "unknown" and prints nothing), `context.ts`, the unhandled-rejection guard, and the `HelioRequestUrlError` text (origin and pathname only). None of them prints raw userinfo.
- **Real Node 22 fetch probe** (the tests only use a fake fetch): a scratch script `.concertino/scratch/HEL-1904/realfetch.mts` ran `HelioHttpClient.get` with the default deps against three bases: the plain one, `p@ss|w;rd`, and user-only. In every case the message was `Could not reach the Helio backend at https://***@h.test:8443/helio. Is it running? (Request cannot be constructed from a URL that includes ...: https://***@h.test:8443/helio/api/x)` and the leak list was `[]`. The real runtime wording is scrubbed, not only the test's wording.
- **AC2, red on main (reproduced)**: I restored `httpClient.ts`, `index.ts` and `requestUrl.ts` from the base and ran the two new suites: `Tests: 13 failed, 1 passed, 14 total`. The one pass is the localhost guard. I then restored the files and `git status` was clean.
- **AC2, failable by mutation (my own runs, each restored)**:
  - (d) network message reverted to `this.baseUrl`: 2 failed, both on the normalized fixture. This confirms the D5 layer is isolated.
  - (f) startup line unmasked: 3 failed.
  - New mutation, `host` changed to `hostname` (port dropped): 10 failed. The AC's "port stays visible" is guarded.
  - The executor's record for (a) to (g) and the evaluator's M2 and M3 agree with what I saw.
- **AC3, labels**: the test is renamed to `GUARD buildRequestUrl gives one URL...`. I re-measured the 100,000-slash comment's claim by swapping in `s.replace(/\/+$/, "")`: the test failed at 9502 ms against the 2000 ms bound. The comment says 9815 ms, so its claim holds.
- **Gates (fresh runs)**:
  - From the worktree root, `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src`: 81/81 suites, 895/895 tests, exit 0.
  - `npm --prefix helio-mcp run typecheck`: exit 0.
  - `credential` (case-insensitive) appears 0 times in the added `helio-mcp/` lines, so `CredentialSurfaceEnumerationSpec` cannot be affected. The evaluator also ran that spec: 3 succeeded.
- **Standing Constraint C1**: every layer has its own red mutation. The leak tests assert that both the raw and the serialized forms are absent.

### Verdict: CONFIRM

### Non-blocking notes

- The spec scenario names the input `http://localhost:8080` but the test feeds `http://localhost:8080/`. It is equivalent after `loadConfig`, but adding the literal no-slash input as a case would match the scenario word for word. The evaluator noted this too.
- `scrubUrlUserinfo` replaces `user@` for a user-only URL. A backend message that contains the same `user@` text (for example an email address) would be over-masked. The design already accepts this.
- There is no UI change, so step 4 was skipped and no servers were started.
