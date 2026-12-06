## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD 3a4d75ab35d546076805f97040af3e397b2266ba (branch bug/mfa-routes-require-session/HEL-1995; change dir untracked).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/mfa-routes-require-session/HEL-1995`.
- `MfaRoutes.scala` (84 lines): five authenticated routes as described; the three body routes run `entity(as[...])` before the
  service call (lines 61-81), so the D2 premise (a PAT with a malformed body gets 400 today) holds.
- `ServiceResponse.runWith[A](Future[Either[ServiceError, A]])(A => Route)` exists (ServiceResponse.scala:67) and maps
  `Left` through `completeError`, so D2 is implementable as written.
- `MfaService.scala` is 297 lines with no `ServiceError.Forbidden(` today; `requireCurrentAuth` -> `verifyCurrentCode`
  advances `last_used_step` / consumes a backup code (lines 224-246) before the action, and every audit call passes
  `tokenId = user.tokenId` (lines 99, 109, 115). D1's "guard first" is the right placement.
- Mount: `ApiRoutesTree.scala:149-151` inside `authDirectives.authenticate`; public `verifyRoute` at :125 is unaffected.
- `confineScopedToken` (AuthDirectives.scala:159-180) already answers a scoped PAT on any non-`hooks` path with
  `403 ErrorResponse("Forbidden")`, ahead of the branch split. D3's handling is correct (a scoped PAT is already refused).
- Pin mechanics: `forbiddenProducerCounts` counts lines containing `ServiceError.Forbidden(` per file
  (ExistenceNotLeakedRows.scala:190-194); the HEL-1858 precedent entry and the archived classification row
  (forbidden-classification.md:50) exist as the design says. `"MfaService.scala" -> 1` is the correct pin if D2 reuses
  `requireSession` (no producer in `MfaRoutes.scala`).
- Spec delta: an ADDED requirement in `totp-mfa-enrollment`; no existing spec (`audit-mutation-instrumentation`,
  `audit-actor-attribution`, `totp-mfa-enrollment`) requires PAT-driven MFA management, so no MODIFIED delta is needed.
- Callers: frontend `authService.ts` uses the cookie client; `helio-mcp/e2e/connectMcpBrowser.ts:72-80` enrolls with a
  session cookie + CSRF header. Correct as far as it goes.
- Existing backend tests that call `/api/auth/mfa/*` with a bearer token:
  `grep -rln "auth/mfa" backend/src/test | xargs grep -ln "OAuth2BearerToken|helio_pat|Bearer"` ->
  `AuditMutationInstrumentationRefreshSpec.scala`, `AuditMutationInstrumentationBatchAndActorSpec.scala`. The latter
  uses bearer headers only elsewhere (its MFA calls are the public `verify` and `enableMfa`, which uses a session cookie,
  AuditMutationInstrumentationSupport.scala:210-215). The former is a real PAT caller -- see Change Request 1.

### Verdict: REFUTE

### Change Requests

1. **An existing test asserts the exact behaviour this change removes, and the plan does not account for it.**
   `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationRefreshSpec.scala:55-97`
   ("record MfaService.confirmEnrollment invoked by a PAT-authenticated caller with source=pat and the token's id")
   mints a PAT and posts `POST /api/auth/mfa/enroll/confirm` with `Authorization: Bearer <pat>`, asserting `200`, one
   `auth.mfa.enable` row, `source=pat` and a defined `actorTokenId`. After D1/D2 it must go red. design.md's Context
   ("No PAT caller ... exists"), D4 ("the existing `MfaApiRoutesSpec` must stay green unmodified") and tasks 3.1
   ("green unmodified (except the pin)") are therefore wrong about the test tree, and task 3.3's shards
   (`com.helio.api.routes.auth`, `com.helio.api.http`, `com.helio.services.auth`) do not include `com.helio.api`, so
   the breakage would first surface in CI. Required: name this test in design.md and tasks.md and state its fate
   explicitly -- e.g. rewrite it to assert the PAT confirm is `403` with no `auth.mfa.enable` row and the pending secret
   unconfirmed (it then doubles as an audit-side proof of "no audit event"), or delete it with a stated reason. Either
   way, state whether it was the only proof of PAT `source`/`actor_token_id` attribution on a still-PAT-reachable path,
   and if it was, keep that attribution covered on another mutation. Correct the Context premise sentence accordingly.

2. **Widen the verification shards to cover every spec that touches these routes.** Task 3.3 must include
   `com.helio.api.AuditMutationInstrumentation*` (Refresh, BatchAndActor) and the `LoginLockout*` specs in
   `com.helio.api.routes.auth` (they call `enableMfa` through the session routes; they are already in the routes.auth
   package but should be named in 3.1 as a session-parity guard). Derive the list from
   `grep -rln "auth/mfa\|MfaService" backend/src/test` rather than from memory, and record the grep in evidence.

### Non-blocking notes

- D2 placement: say whether the guard sits before or after the method directive (`get`/`post`). Placed before it, a
  PAT using the wrong method on a matched path gets 403 instead of 405; harmless for a session, but pick one and test it.
- D4 red claim "showing PAT 200/204": the scoped-PAT `disable` case is already a 403 (`ErrorResponse("Forbidden")` from
  `confineScopedToken`) on unmodified code, so it will be green in the red run; the scoped case must not assert the new
  "Managing MFA requires signing in" message. Say so in D4 so the red evidence is not read as incomplete.
- After the guard, `tokenId = user.tokenId` in MfaService's three audit calls is always `None`; leave as is (no
  behaviour change) or note it, but do not let it drive a refactor.
- Mutation m1 (drop route guard only) correctly identifies only the malformed-body cases as red; good. Ensure the
  direct `MfaService` unit check (task 1.2) asserts "no repository call" observably (e.g. a pre-seeded row unchanged or
  a stub repository), not only the `Left` value.
