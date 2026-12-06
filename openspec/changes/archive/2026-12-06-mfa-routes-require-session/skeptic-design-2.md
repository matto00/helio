## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: HEAD 3a4d75ab35d546076805f97040af3e397b2266ba (branch bug/mfa-routes-require-session/HEL-1995; the change dir is untracked).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/mfa-routes-require-session/HEL-1995`.
- **Round 1 CR1 (the HEL-483 PAT test) is addressed.** `AuditMutationInstrumentationRefreshSpec.scala:55-97` enrolls with a
  SESSION cookie (`Post("/api/auth/mfa/enroll")` + cookie + CSRF, then reads `secret`), mints a PAT through session `POST /api/tokens`,
  and confirms with the PAT, asserting `200`. After the change, D6's rewrite (PAT confirm gives `403`, zero `auth.mfa.enable` rows, pending
  secret unconfirmed) is implementable, because the pending secret comes from the session call and not the PAT. design.md
  Context now names the test and corrects the "no PAT caller" premise ("No production client ... One existing TEST is a PAT caller").
  D4, D6, tasks 1.3 and proposal Impact all state what happens to the test. The replacement attribution claim also holds:
  `AuditMutationInstrumentationBatchAndActorSpec.scala:334` "record the same dashboard update via a PAT bearer with
  source=pat and the resolving token's id" exists and uses `OAuth2BearerToken` (lines 339, 353).
- **Round 1 CR2 (shards) is addressed.** Task 3.3 runs the grep, saves it as evidence, and adds `com.helio.api.AuditMutationInstrumentation*`.
  Task 3.1 names the `LoginLockout*` specs as a session-parity guard. I re-ran `grep -rln "auth/mfa\|MfaService" backend/src/test`:
  it returned 12 files, the same set as the design.md Context list.
- I checked that no other test in that list is a PAT caller of an authenticated MFA route. `LoginLockoutRoutesSupport.authedRoutes`
  (line 109-110) sends a session cookie plus CSRF. `PublicRouteOwnerIdLeakApiSpec:352` calls only the public `verify`. The
  GoogleOAuth support files and `AuthServiceSupport` construct `MfaService` and send no MFA requests. `MfaApiRoutesSpec`,
  `MfaApiRoutesSupport` and `MfaServiceSpec` contain no `Bearer` or `tokenId`.
- Non-test callers: `grep -rln "auth/mfa"` over e2e, frontend/src and helio-mcp found only the cookie `httpClient`/authService/settings
  thunks and `helio-mcp/e2e/connectMcpBrowser.ts`. The design's "no production PAT caller" claim holds.
- `MfaRoutes.scala` (84 lines) matches design D2. Each of the five routes is `path(...)` then `get`/`post`, with `entity(as[...])` inside
  the method directive, so the planned guard position (inside the method directive, before `entity`) is well defined.
  `ServiceResponse.runWith[A](Future[Either[ServiceError, A]])(A => Route)` exists at ServiceResponse.scala:67.
- `MfaService` public methods are `status` (l.47), `startEnrollment` (67), `confirmEnrollment` (93), `regenerateBackupCodes` (107) and
  `disable` (113). All return `Future[Either[ServiceError, _]]`, and the file has no `ServiceError.Forbidden` today. That supports the pin `"MfaService.scala" -> 1`.
- Pin mechanics: `ExistenceNotLeakedRows.scala:190` `forbiddenProducerCounts` and `:225-228` HEL-1858 entry `"ApiTokenService.scala" -> 2`.
  The classification row is at `archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md:50`. D5 is concrete.
- Scoped PAT: `AuthDirectives.confineScopedToken` (l.159-180) completes `403 ErrorResponse("Forbidden")` for a scoped token on any
  non-`hooks` first segment. D3's statement that the scoped case is green in the red run by design, with no message assertion, is correct.
- D4's DB snapshot column names match `V89__totp_mfa.sql`: `user_mfa(totp_secret, enabled, last_used_step, verified_at)` and
  `mfa_backup_codes(used_at)`.
- Spec delta: the existing `openspec/specs/totp-mfa-enrollment/spec.md` has six requirements and none mentions PAT or token, so an ADDED
  requirement does not conflict. The scenarios cover every AC (PAT 403 plus no change on all five routes, malformed body, session parity).
- `ApiTokenSessionOnlySpec` (cited as a pattern and as a guard in 3.1) exists at `backend/src/test/scala/com/helio/api/ApiTokenSessionOnlySpec.scala`.
- CLAUDE.md: the new bullet goes on a different line from the `/api/tokens` bullet (line 199), as the driver brief requires.
- Placeholders and contradictions: none found. Every task has an observable done signal (red .txt, mutations, pin red then green, grep evidence).
  Scope matches the ticket's three ACs, with no work outside them.

### Verdict: CONFIRM

### Non-blocking notes

- D2 says a wrong method on a matched path is "`405` for every caller" today. I did not measure this; it depends on how the full
  `ApiRoutes` tree's rejection handler collapses rejections. The spec should assert the status observed on unmodified code in the
  red run, not a value written from memory. If that status is not 405, adjust the assertion and the D2 sentence. Do not change the routing.
- `GET /api/auth/mfa/` (trailing slash) also matches `pathEndOrSingleSlash`. Adding one PAT case for it is cheap.
- After the guard, the three `tokenId = user.tokenId` audit arguments in MfaService are always `None`. D6 correctly leaves them unchanged.
