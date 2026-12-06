## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: `eb5a187f7369f1ce9fbe72d184ae4b2d31223bcc` (cycle-2 commit eb5a187f7 on top of c7ca28c33, which cycle 1
reviewed). Diff base resolved live: `17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6`.

The cycle-2 commit changes only backend test files, design.md, files-modified.md and the committed evaluation-1.md.
`git diff c7ca28c33 HEAD -- frontend schemas backend/src/main` is empty, so the production code, the frontend and the
contract are byte-identical to what cycle 1 gated and reviewed in the UI.

### Phase 1: Spec Review — PASS

- Cycle 1's three change requests are each addressed in the tree:
  - CR1: `ApiRoutesCorsExposeRunGuardSpec` overrides the fixture's `rateLimitConfig` with `RateLimitConfig(120, 60)`, with
    the import at the top of the file and a reason comment.
  - CR2: `GoogleOAuthRoutesSupport.cleanDb()` resets `boundNonce = ""`. The forged-state test
    (`GoogleOAuthRoutesSpec.scala:113`) now does a real legacy kickoff first and asserts `boundNonce should not be empty`,
    so it always sends a well-formed cookie. That means it reaches `validateCsrfState`, which is the path the test is
    named for.
  - CR3: the MFA test is renamed ("...with no session cookie...") and tightened. It now asserts that the only Set-Cookie
    names are exactly `Seq("helio_oauth_binding")`, which is stronger than cycle 1's "not helio_session".
- The non-blocking suggestions are taken:
  - The `GoogleOAuthStartSeamSpec` doc and `info` line now attribute the 401 to the pre-change tree.
  - The null `AuthService` in `GoogleOAuthTokenExchangeSpec` has a reason comment.
  - `CapabilityTokenNoLogSinkSpec` uses `OAuthBindingCookie.Name` instead of the literal.
  - design.md has a new D11 that documents the `tokenEndpoint` hook as a constant with nothing taken from the request.
- C1 still holds. The whole base diff of `CapabilityTokenNoLogSinkSpec` is the imports, the `bindingNonce` canary and the
  cookie header on the forced NUL-state request. No assertion line changed. The cycle-2 edit only swapped the cookie-name
  literal for `OAuthBindingCookie.Name`.
- C2 is unaffected (no probe or cookie code changed).
- Everything else from evaluation-1 Phase 1 stands unchanged: the acceptance criteria, the folded nits, the HEL-1856
  refusals, and no HEL-1858 or HEL-1987 files touched.

### Phase 2: Code Review — PASS

Gates I ran at this HEAD:
- `npm run lint`: exit 0. `npm run format:check`: clean, including the new markdown. `npm run check:schemas`: in sync.
- Root jest: 127 suites, 1288 tests passed.
- I did not re-run the frontend jest suite or the frontend build. The frontend is byte-identical to c7ca28c33, where my
  own cycle-1 runs passed (1103 suites, 11414 tests; build OK).
- `RATE_LIMIT_REQUESTS_PER_WINDOW=3 sbt "testOnly com.helio.api.ApiRoutesCorsExpose*"`: 14 passed, 0 failed. Cycle 1
  measured 13/14 at c7ca28c33 with the same command and the RunGuardSpec row-7 failure. That earlier run is the red for
  this fix.
- `sbt 'testOnly com.helio.api.routes.auth.GoogleOAuthRoutesSpec -- -z "forged"'`, the forged-state test alone: passed.
- `sbt "testOnly com.helio.api.routes.auth.* com.helio.infrastructure.persistence.auth.* com.helio.api.routes.dashboards.CapabilityTokenNoLogSinkSpec com.helio.api.ApiRoutesCorsExpose*"`:
  30 suites, 199 tests passed, 0 failed, 0 canceled.
- These targeted runs cover every file cycle 2 changed. Main sources are unchanged since cycle 1's full 8-shard
  `testFull`, which had 0 failures.

Review of the cycle-2 diff:
- The `boundNonce` reset makes the implicit cookie order-independent for every test that calls `cleanDb()` first.
  Specs that drive a kickoff still set their own nonce through `extractStateFromLocation`, so
  `GoogleOAuthRefusalRoutesSpec` and `AuthErrorSeamSpec` still go through the binding and pass.
- "return 400 when state is missing" stays a check of the missing-state short-circuit, as its name says.
- No new FQNs or escape hatches. No touched file is near ~400 lines.
- Residual (non-blocking): I could not directly observe the forged-state test reaching the DELETE. Slick statement
  DEBUG logging does not show in a single `testOnly` run. The `boundNonce should not be empty` guard and the route code
  (state plus cookie leads to `validateCsrfState`) establish it.

### Phase 3: UI Review — PASS

- No UI-affecting file changed in eb5a187f7. Frontend, schemas and backend main sources are byte-identical to c7ca28c33.
- Cycle 1's live UI review therefore still applies to the exact same code. It ran at port 7289, on /login and /register,
  in both themes, and checked the pending/disabled style, the live start and refused callback, the breakpoints, and the
  console.
- Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1857/evidence/eval1-login-dark-google-disabled.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1857/evidence/eval1-register-light-1440-google-disabled.png`

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- none new
