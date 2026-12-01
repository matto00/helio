## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `483ab06845dbdcde3d016003bdb77310033030e4` against base `b781a193998cf12d126e1e9150fa253191a1c8f9`
(resolved live via `resolve-review-base.sh`, exit 0). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio
branch=bug/completion-stale-session-cookie/HEL-1923`.

### What I verified (with evidence)

- **Origin of the 401 and how narrow the fix is.** I read `AuthDirectives.scala`. `optionalAuthenticate` sends
  `complete(401)` on `Success(None)`. The new `completionIdentity` (l.117-126) is the same chain, except that
  `Success(None)` maps to `provide(None)`. `Failure` still answers 401, and `Some(user)` passes through unchanged.
  The diff does not touch `authenticate` or `optionalAuthenticate`. In `ApiRoutes.scala` (~l.955-971), the new
  branch is a non-consuming `pathPrefixTest("connectors" / "completion")`. It sits inside
  `requireCsrfHeader` -> `rateLimit` -> `confineScopedToken`, after `pathPrefix("auth")` and before
  `optionalAuthenticate`. `ConnectorCompletionRoutes` was removed from the `optionalAuthenticate` concat. No other
  route mounts `completionIdentity` (`grep` finds it only at the mount and the definition).
- **The completion token still authorizes.** With a stale cookie and an invalid token, the response is
  byte-identical to the no-cookie refusal: `400 {"message":"This completion link is invalid or has expired"}`. A
  valid foreign session is still refused, and a valid owner session still records `completedBy = ownerId`. My fresh
  sbt run covers both (below).
- **Fresh backend run (mine).** I ran `testOnly` on ConnectorCompletionStaleSessionApiSpec,
  ConnectorCompletionLookupApiSpec, CompletionTokenNoLogSinkSpec, ConnectorCompletionServiceSpec and
  AuthDirectivesSpec against the lane DB. Result: exit 0, `Tests: succeeded 54, failed 0`. Transcript:
  `/home/matt/Development/helio/.concertino/scratch/HEL-1923/skeptic-green.txt`.
- **My own mutation, not in the executor's set.** I changed `pathPrefixTest` to the consuming `pathPrefix`. The
  stale-session spec went red: 7 failed, 3 succeeded, including the no-cookie anonymous case. That proves the spec
  pins the mount's non-consuming gate. I restored the file with `git checkout --`, and `git status` shows only the
  pre-existing untracked `evaluation-2.md`. Transcript:
  `/home/matt/Development/helio/.concertino/scratch/HEL-1923/skeptic-mut-consuming.txt`.
- **Executor mutation transcripts M1-M4.** I read the transcripts. Each one fails the named tests for the right
  reason:
  - M1 and M2: the 4 stale-cookie cases fail with 401.
  - M3: only the optional-auth 401 regression fails.
  - M4: the owner case fails (`Some("anonymous")` != owner id) and the foreign-session refusal fails (200 != 400).
- **Red before implementation.** Commit `835635e2e` contains only the specs, artifacts and red evidence (no
  `backend/src/main` file). The implementation is in the later commit `3421b9d36`.
  - `red-1-backend.txt`: the 4 stale-credential cases fail with `401 was not equal to 200/204` and
    `(401, Unauthorized) != (400, curated)`. The regression cases pass on main.
  - `red-2-e2e.txt`: the form case fails because the Bearer field is not found. The `/home` -> `/login` regression
    case passes.
- **Fresh e2e (mine).** I ran it against the lane servers on 7355/10262, with lane DB and `DEV_PORT` set:
  `hel1923-completion-stale-session.spec.ts` (2 tests) and `hel1010-completion-token-transport.spec.ts`. Result:
  3 passed. The throwaway users were deleted by the spec teardown.
- **Live probe with a stale cookie (curl, backend 10262).**
  - `POST /api/connectors/completion/lookup` (bad token) -> 400 with the curated message, not 401.
  - `GET /api/dashboards` -> 401.
  - `GET /api/dashboards/<uuid>/panels` -> 401.
- **AC trace.**
  - AC1 (the stale-cookie link reaches the form): the e2e test plus backend spec lines 66-80.
  - AC2 (the token authorizes and session handling elsewhere is not weakened): `completionIdentity` is scoped to
    one path. Regression tests cover the optional-auth route, the authenticated route and the removed
    `GET .../lookup`. M3 shows the optional-auth regression test can fail.
  - AC3 (red on main, committed as `.txt`): `red-1-backend.txt` and `red-2-e2e.txt` in `835635e2e`.
- **Spec delta.** It matches the behaviour. The expired-row case is not tested directly, and design D4 says so.
  `SlickUserSessionRepository.findValidSession` filters `expiresAt > now`, so an expired row resolves to `None`,
  the same path as an unknown token.
- **UI.** The only frontend change is a header comment in `connectorCompletionService.ts`, so there is no visual
  surface to judge. Step 4 is skipped apart from the e2e render check above.

### Verdict: CONFIRM

### Non-blocking notes
- No test uses a real expired `user_sessions` row. The behaviour follows from the unchanged repository filter, and
  the gap predates this change. The evaluator already suggested it as a follow-up.
- A stale cookie together with a valid PAT is now anonymous on the completion routes instead of 401. Design Risks
  records this, and it adds no capability.
- `evaluation-2.md` is untracked in the worktree. The orchestrator should commit it with the delivery.
