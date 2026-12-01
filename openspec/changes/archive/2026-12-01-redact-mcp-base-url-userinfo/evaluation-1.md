## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 426eb9ce7ef274336b4f5a69aa6e79184e6df502 (base d3c82435a0902f3c4b1f7769c095b63aaad15ab3, resolved live with resolve-review-base.sh).

### Phase 1: Spec Review — PASS
Issues: none.

- AC 1 (both sites masked; scheme, host, port and path prefix visible): `index.ts:46` prints `maskUrlUserinfo(config.baseUrl)`. `httpClient.ts:470` names `displayBaseUrl`. The planning additions are covered too. The fetch TypeError cause text and `HelioApiError.url` go through the constructor chokepoint (`httpClient.ts:56-71`, mask plus scrub), and the 429 warn line (`httpClient.ts:398`) is masked.
- AC 2 (red on main, failable by mutation): I reproduced it myself. I reverted `httpClient.ts`, `index.ts` and `requestUrl.ts` to the base and ran the two new suites: 13 failed, 1 passed. The one pass is the localhost as-loaded guard, which matches red-run.txt. Mutations are covered below.
- AC 3 (stale labels): "RED-FIRST buildRequestUrl gives one URL..." is now GUARD. The 100,000-slash comment now records a measured failure (9815 ms against the 2000 ms bound). I did not re-measure that number myself.
- Tasks 1.1-3.5 are all done and match the diff. There is no scope creep, and requests still use the raw `this.baseUrl`.
- Standing Constraint C1 (every masking layer is proven by its own mutation; leak tests use the normalization-sensitive fixture): honored. mutation-record.txt shows (a)-(g) each going red. Mutation (d) isolates the D5 layer only through the normalized fixture, as the design says it must. Both fixtures are asserted against raw and serialized forms (`FORBIDDEN` list).
- Remaining print sites: I swept them. `http.ts`, `context.ts`, `unhandledRejectionGuard`, `patCheck` and `familyClient` either print no base URL or route through `HelioApiError`. HTTP mode builds `HelioHttpClient` with `apiBaseUrl` (`httpApp.ts:215`), so it is covered by the same class.
- Red commit with `git commit -n`: acceptable. The CLAUDE.md rule asks that a bypass be called out explicitly and followed by a fix commit. Commit fb0515a8d's subject says "hook bypassed: red by design; green fix commit follows", and 426eb9ce7 is that fix commit. Every gate is green at HEAD.

### Phase 2: Code Review — PASS
Gates, run fresh in WORKTREE_PATH. None of the changed paths match `frontend/**` or `backend/**`, so I ran the helio-mcp gates plus root lint and format on the changed files:
- `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src` (from the worktree root): 81/81 suites, 895/895 tests pass.
- `npm --prefix helio-mcp run typecheck`: clean.
- `npx eslint --max-warnings=0` on the changed helio-mcp files: 0 problems.
- `npx prettier --check` on all changed files: clean.
- Backend `sbt -J-Xmx3g "testOnly *CredentialSurfaceEnumerationSpec"` (helio_hel1904 DB env): 3 succeeded, 0 failed.
- `credential` (case-insensitive) appears 0 times in the added lines under `helio-mcp/`. The only hits are in openspec planning and review files, which the backend spec does not scan.

My own mutations, each applied alone and restored, with `git status` clean afterwards:
- M1: network-failure message reverted to `${this.baseUrl}` (design (d)). 2 failed: the normalized fixture's network-failure and tool-result tests. This confirms the D5 layer is isolated.
- M2 (new): scrub replaces only the first occurrence (`text.replace(needle, ...)`). 3 failed: the constructor "twice" test for both fixtures plus a GUARD scrub test.
- M3 (new): scrub needle drops the trailing `@`. 6 failed.

Checklist:
- CONTRIBUTING [mechanical]: no inline fully-qualified names; imports are tidy; file sizes are within budget. No violations.
- DRY/modular: one parse helper (`parseWithUserinfo`) shared by mask and scrub, in the existing URL-helper module (D1).
- Type safety: `fetchImpl as never` in a test fake only; acceptable.
- Security: parse-based masking covers WHATWG oddities, tested via GUARD cases (`https:ops:pw@`, `https:\\`, `https:///`, IPv6, a literal second `@`).
- Tests are meaningful: behavioural red on main, exact-string assertions, and a child-process startup test.
- No dead code, TODOs or over-engineering.

### Phase 3: UI Review — N/A
No UI-trigger paths changed (helio-mcp only). Per instructions, no dev servers were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- The spec scenario "A base URL without userinfo is unchanged" names the input `http://localhost:8080`. The test feeds `http://localhost:8080/`, which works only because `loadConfig` strips the trailing slash. Adding the literal no-slash input as a second case would match the scenario word for word.
- The 9815 ms ReDoS measurement in the D8 comment is the executor's recorded number; I did not re-measure it.
