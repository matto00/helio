## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `3421b9d361d8b2624f1afd780a546eb886c86be8` (commits 835635e2e red tests, 3421b9d36 fix) against
base `b781a193998cf12d126e1e9150fa253191a1c8f9` (resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — FAIL

- AC1 (stale cookie reaches the form): PASS. Backend: `completionIdentity` maps `Success(None)` to anonymous; the
  completion routes are mounted under a non-consuming `pathPrefixTest("connectors" / "completion")` ahead of
  `optionalAuthenticate` (ApiRoutes.scala:955-966). Proven by `ConnectorCompletionStaleSessionApiSpec` and the e2e
  `hel1923-completion-stale-session.spec.ts`, both re-run green by me.
- AC2 (completion token still authorizes; no weakening elsewhere): PASS. `optionalAuthenticate`/`authenticate` are
  untouched; regression tests pin `401 {"message":"Unauthorized"}` for a stale cookie on an optional-auth route
  (`GET /api/dashboards/<id>/panels`), an authenticated route (`GET /api/dashboards`) and the removed
  `GET .../completion/lookup`; the e2e pins `/home` -> `/login`. Valid foreign session still refused (spec l.110-117).
- AC3 (red on main, committed as .txt): PASS. `evidence/red-1-backend.txt` was committed in 835635e2e, which contains
  no `backend/src/main` change; its failures are `401 was not equal to 200/204` and
  `(401, {"message":"Unauthorized"}) was not equal to (400, ...)` (l.252-259): a real 401, not a CSRF 403.
  `evidence/red-2-e2e.txt`: form case red (field never rendered), `/home` regression green.
- Mutations M1-M4 (design D5): transcripts are consistent with each mutation's expected effect. M1/M2 reproduce the
  four stale-cookie reds; M3 reds only the optional-auth regression (`404 Dashboard not found` vs 401); M4 reds the
  owner case (`Some("anonymous")` vs owner id) and the foreign case (`200` vs `400`). I did not re-execute the
  mutations (that needs code edits); I checked that each transcript's failure text matches the named mutation.
- Executor deviation (b), no expired-session-row case: **this leaves no acceptance criterion unproven.** The only
  production code that changed is the directive's mapping of the session lookup's result, and an unknown token and an
  expired row reach that mapping as the same `Success(None)`. The expiry filter
  (`SlickUserSessionRepository.findValidSession`, `s.expiresAt > now`, UserSessionRepository.scala:29) is not
  touched by this diff. The stub `UserSessionRepository` in the harness (OutputInsightApiHarness.scala:48) cannot
  represent an expired row, so an "expired" case there would test nothing extra. Residual gap: no test anywhere uses a
  real expired `user_sessions` row (ApiRoutesSpec.scala:2180 "expired or unknown" uses an unknown bearer). That gap
  predates this change and is not widened by it.
- **Planning artifacts do not reflect the final behavior (FAIL item).** design.md still describes things that are not
  true of the implementation, and neither deviation is recorded anywhere in the change dir:
  - design.md:6 and design.md:67 say the 401 body is `{"error":"Unauthorized"}`. The real body is
    `{"message":"Unauthorized"}` (`ErrorResponse(message)`, ResourceProtocol.scala:9), and the spec asserts that.
  - design.md:62-64 (D4) lists "an expired-session cookie (row with `expires_at` in the past) x {lookup, submit}" as
    a backend test case. No such case exists (deviation (b) above).
- All tasks checked and consistent with the diff; no scope creep (frontend change is a header comment only); spec
  delta matches implementation; CONSTRAINTS C1-C14: no violation visible in the diff or evidence.

### Phase 2: Code Review — PASS

Gates, run fresh by me in WORKTREE_PATH at 3421b9d36:
- `npm run lint`: clean. `npm run format:check`: clean. `npm run check:scala-quality`: clean (soft warnings only,
  none new).
- `npm test`: exit 0. Root 91 suites / 957 tests; frontend 958 suites / 11205 tests, all passed.
- `npm --prefix frontend run build`: exit 0.
- `sbt -J-Xmx3g testFull` in 4 shards (`HELIO_TEST_SHARD_INDEX=0..3`, `HELIO_TEST_SHARD_COUNT=4`, nice 19): every
  shard exit 0 and `[success]`. Succeeded 2428 + 2899 + 2685 + 2824 = 10836, failed 0, canceled 5 (opt-in
  measurement tests, `HELIO_MEASURE`/heap-budget). `ConnectorCompletionStaleSessionApiSpec` ran in shard 0, all 10
  cases green.

Review:
- `completionIdentity` (AuthDirectives.scala:110-126) reuses the private `identity` chain and keeps `Failure(_)` a
  401, as D2 specifies; scaladoc limits its use to the completion mount. It repeats `optionalAuthenticate`'s 9-line
  shape with one arm changed. That is acceptable for a security-relevant directive, where a shared helper with a flag
  would be harder to audit.
- The mount sits inside `requireCsrfHeader`, `rateLimit` and `confineScopedToken` (unchanged outer wrappers). The gate
  is the non-consuming `pathPrefixTest`, and the no-cookie lookup/submit case pins it. Fall-through for a non-matching
  method stays 401 (the removed-GET regression test).
- Tests are meaningful: each production change is failable (M1-M4) and the regressions fail under M3.
- No dead code, no TODOs, no inline FQNs, comments updated at all three mount references.
- File size: ApiRoutes.scala is 1198 lines (pre-existing, over budget); this adds 7 net lines. Not blocking.

### Phase 3: UI Review — PASS

Servers started with start-servers.sh on 7355/10262 against `helio_hel1923` (`ANTHROPIC_API_KEY` empty), PASS
servers; stopped with stop-servers.sh afterwards (`STOPPED ports=7355,10262`). The shared MCP browser was not used.
A standalone Playwright probe opened fresh contexts with a stale `helio_session` cookie, so no cookie was set in a
shared browser. Probe script and output: `/home/matt/Development/helio/.concertino/scratch/HEL-1923/eval1/ui-probe.cjs`
and `ui-probe.out`. The throwaway user `ba1aabf2-9dfd-40cb-8376-f27339253b9c` was deleted by exact id.

- e2e: `hel1923-completion-stale-session.spec.ts` (2 tests) and `hel1010-completion-token-transport.spec.ts`: 3 passed
  (2 workers, `--project=dev`, lane DB).
- Happy path: at 1440/1100/768/375 the page stays on `/connectors/complete`, the form renders, and the lookup returns
  `200`. At 1440 the credential was typed, Tab moved focus to "Submit credential", Enter submitted (`204`), and
  "Credential submitted" showed. Horizontal overflow 0 px at every width.
- Unhappy paths with a stale cookie: invalid token and already-used token both show "This completion link is invalid
  or has expired. Ask for a new one." on `/connectors/complete` (lookup `400`), with no redirect and no blank screen.
- Regression: stale cookie on `/home` ends on `/login`.
- Console: the only errors are browser network-log lines. One is `401` for the boot-time `GET /api/auth/me`, which
  existed before this change and is exempt from the redirect. The others are the expected `400`s on the invalid-token
  case. There is no uncaught exception and no app `console.error`.
- Screenshots (supplementary, kept outside the worktree):
  `/home/matt/Development/helio/.concertino/scratch/HEL-1923/eval1/completion-stale-{1440,1100,768,375}.png`,
  `completion-stale-invalid-token.png`. The claims above rest on the probe's printed pathnames, statuses and
  overflow numbers, not on the images.

### Overall: FAIL

### Change Requests

1. `openspec/changes/completion-stale-session-cookie/design.md`: make the planning record match what shipped.
   - l.6 and l.67: replace `401 {"error":"Unauthorized"}` with `401 {"message":"Unauthorized"}`.
   - D4 (l.62-64): remove the "expired-session cookie (row with `expires_at` in the past)" case, or mark it as not
     implemented. Add a short note on why: the route harness uses a stub `UserSessionRepository` that cannot hold an
     expired row; an expired row and an unknown token both reach `completionIdentity` as `Success(None)`; and the
     expiry filter in `SlickUserSessionRepository.findValidSession` is unchanged by this change.

   Documentation only. No code or test change is required.

### Non-blocking Suggestions

- An optional follow-up, not for this ticket: there is no test anywhere that uses a real expired `user_sessions` row
  against `SlickUserSessionRepository.findValidSession`. A small repository spec on the embedded Postgres would close
  that gap. It predates this change.
- With a stale cookie and a valid PAT, the cookie still wins in `resolveIdentity`, so the request is now anonymous
  instead of `401`. This is harmless because the token authorizes the request, but the design's Risks section could
  mention it.
