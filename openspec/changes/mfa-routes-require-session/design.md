## Context

- `MfaRoutes.authenticatedRoutes(user)` (`api/routes/auth/MfaRoutes.scala`, 84 lines) is mounted at
  `api/ApiRoutesTree.scala:151` inside the shared `authenticate` block (session cookie or PAT). Five routes:
  `GET /api/auth/mfa` (status), `POST enroll`, `POST enroll/confirm` (`MfaConfirmRequest`),
  `POST backup-codes/regenerate` and `POST disable` (`MfaReauthRequest`). The body routes parse with `entity(as[...])`
  in the route, before the service is called.
- `MfaService` (`services/auth/MfaService.scala`, 297 lines) has no credential-type check and no
  `ServiceError.Forbidden` producer today. `regenerateBackupCodes`/`disable` go through `requireCurrentAuth`, whose
  success path has side effects before the guarded action: a valid TOTP advances `last_used_step`
  (`updateLastUsedStep`) and a valid backup code is consumed (`consumeBackupCode`). `confirmEnrollment` advances the
  step and enables MFA; `startEnrollment` upserts a fresh pending secret.
- `AuthenticatedUser.tokenId` is `Some` exactly when the caller authenticated with a PAT
  (`domain/model/UserAndTokenModels.scala`).
- Precedent on main (HEL-1858, 3a4d75ab3): `ApiTokenService.create`/`revoke` return
  `ServiceError.Forbidden(SessionRequiredMessage)` when `user.tokenId.isDefined`, before validation and any repository
  call; pinned as `"ApiTokenService.scala" -> 2` in `ExistenceNotLeakedRows.expectedForbiddenProducers` with a row in
  `openspec/changes/archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md`.
  `ExistenceNotLeakedRoutesSpec` "pin the per-file count of ServiceError.Forbidden producers" fails until both change.
- Callers verified (Setup premise check): the web client calls these routes through the cookie `httpClient`
  (`frontend/src/features/auth/services/authService.ts`); `helio-mcp/src` never calls them;
  `helio-mcp/e2e/connectMcpBrowser.ts` enrolls with a session cookie. No production client (web or helio-mcp) calls
  any of these routes with a PAT, so the driver's "escalate if status would break a client" condition does not apply.
- One existing TEST is a PAT caller (design-gate round 1, change request 1):
  `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationRefreshSpec.scala` "record
  MfaService.confirmEnrollment invoked by a PAT-authenticated caller with source=pat and the token's id" (HEL-483)
  confirms enrollment with a PAT and asserts `200`, one `auth.mfa.enable` row with `source=pat` and a defined
  `actorTokenId`. It asserts exactly the behaviour this change removes, so it goes red (see D6).
- Every backend spec touching these routes or the service, from
  `grep -rln "auth/mfa\|MfaService" backend/src/test`: `services/auth/MfaServiceSpec`, `services/auth/AuthServiceSupport`,
  `api/AuditMutationInstrumentation{Refresh,BatchAndActor}Spec` + `AuditMutationInstrumentationSupport`,
  `api/routes/auth/{MfaApiRoutesSpec,MfaApiRoutesSupport,LoginLockoutRoutesSupport,GoogleOAuthRoutesCallbackSpec,
  GoogleOAuthRoutesSupport,GoogleOAuthPkceSpec}`, `api/routes/dashboards/PublicRouteOwnerIdLeakApiSpec`. Only the
  HEL-483 test above calls an authenticated MFA route with a bearer token (BatchAndActor's MFA calls are the public
  `verify` and the session-cookie `enableMfa`, `AuditMutationInstrumentationSupport.scala:210-215`).

## Goals / Non-Goals

**Goals:** every authenticated MFA route refuses a PAT with `403` and touches nothing; session behaviour byte-identical;
proof through the real `ApiRoutes` tree, red first.

**Non-Goals:** `POST /api/auth/mfa/verify` (public, HEL-499 lockout untouched); `/api/tokens`; any client, schema or
migration change; a generic `authenticateSessionOnly` directive for other route families.

## Decisions

**D1. One guard in `MfaService`, applied first in every public authenticated method.** Add
`MfaService.requireSession(user: AuthenticatedUser): Either[ServiceError, Unit]` returning
`Left(ServiceError.Forbidden(MfaService.SessionRequiredMessage))` when `user.tokenId.isDefined`, else `Right(())`.
`SessionRequiredMessage = "Managing MFA requires signing in"`. `status`, `startEnrollment`, `confirmEnrollment`,
`regenerateBackupCodes` and `disable` each check it before any repository call (so `requireCurrentAuth` never runs for
a PAT and no step advances / no backup code is consumed, and no audit event fires). This is the file's single
`ServiceError.Forbidden` producer, so the pin is `"MfaService.scala" -> 1`. Why the service, as in HEL-1858: the rule
also covers any future caller of the service, and it follows the HEL-1713/HEL-1858 precedent. Alternative rejected: a
second mount point outside `authenticate` with a session-only directive — it splits one path prefix across two mounts
for no gain.

**D2. The routes check the same guard before parsing a body.** HEL-1858 left `entity(as[...])` ahead of the service,
so a PAT with an unparseable body gets `400` there. For MFA the AC is "every route returns 403 to a PAT caller", so in
`MfaRoutes.authenticatedRoutes` each of the five matched routes first runs
`ServiceResponse.runWith(Future.successful(mfaService.requireSession(user)))(_ => <existing route body>)`, which maps
the `Forbidden` through the existing `ServiceResponse` error path (same `403` + `ErrorResponse` as every other
`Forbidden`). The guard sits inside each `path(...)` AND inside its method directive (`get`/`post`), immediately
before `entity(as[...])` (or the service call for `status`/`enroll`), so a wrong method on a matched path is still
rejected by the method directive exactly as today (`405` for every caller; the spec asserts this for a PAT on one
route), and an unknown subpath under `/api/auth/mfa/` still
falls through exactly as today (no new answer for unmatched paths), and the route adds no new `Forbidden` producer
(it reuses the service's). The service-level check (D1) stays as defence for non-route callers; a PAT reaching the
service through the route is refused twice by the same function, which is harmless.

**D3. Uniform answer, no oracle.** The decision depends only on the caller's credential type, never on the account's
MFA state or the code supplied, so a PAT learns nothing (enabled vs not, valid code vs not). A scoped PAT is already
refused earlier by `AuthDirectives.confineScopedToken` (`AuthDirectives.scala:159-180`, `403 ErrorResponse("Forbidden")`
on any non-`hooks` path) and is unchanged by this work; the spec asserts the unscoped PAT (the actual gap) on every
route and the scoped PAT on `disable` as `403` with no change, WITHOUT asserting the new message text (its answer comes
from `confineScopedToken`, so that case is green in the red run by design, not incomplete evidence).

**D4. Proof through the real routes, red first.** New spec `backend/src/test/scala/com/helio/api/routes/auth/
MfaSessionOnlyRoutesSpec.scala` (reusing `MfaApiRoutesSupport` if it builds the full `ApiRoutes` tree with PAT
support, else the `ApiTokenSessionOnlySpec` pattern; the executor verifies which, and keeps every new file under ~400
lines, splitting into a support trait if needed). It registers real users, mints a real PAT via the session
`POST /api/tokens`, and for each of the five routes:
- PAT → `403` with the `ErrorResponse` message; a DB snapshot (`user_mfa` row incl. `totp_secret`, `enabled`,
  `last_used_step`, `verified_at`; `mfa_backup_codes` rows incl. `used_at`; `audit_events` rows for the user) taken
  before and after is identical. Cases: MFA-enabled user with a VALID current TOTP (disable, regenerate) and a VALID
  unused backup code (regenerate, disable); pending-secret user with a valid code (confirm); un-enrolled user (enroll,
  status); malformed JSON body on the three body routes (D2); scoped PAT on `disable`.
- Session → the same request answers as before (`200`/`204`/`409`/`401` as the existing `MfaApiRoutesSpec` asserts);
  every existing spec in the Context grep list stays green unmodified EXCEPT the HEL-483 test (D6) and the pin (D5).
- The direct `MfaService` check (task 1.2) proves "no repository call" observably: a pre-seeded `user_mfa` row with
  backup codes is byte-identical after a PAT `disable`/`regenerate`/`confirm` with a valid code (or a stub repository
  that fails the test on any call), not only that the result is a `Left`.
- Red: the spec is run and committed (as `.txt` evidence) against the unmodified code, showing PAT `200`/`204` and
  changed rows. Mutations after green (each reverted; the executor records which assertions each one turns red):
  (m1) drop the route guard (D2) only → the malformed-body cases go red (the service guard still refuses the
  well-formed ones); (m2) drop both guards for one route (e.g. `disable`) → that route's PAT cases go red;
  (m3) invert the predicate to `tokenId.isEmpty` → the session cases go red. A service-guard-only mutation is
  masked by D2 through the routes; the executor adds a direct `MfaService` unit check (PAT user → `Forbidden`, no
  repository call) so D1 is independently failable, and records its red.
- The `ExistenceNotLeakedRoutesSpec` pin test is run red (after D1, before the pin edit) and green.

**D5. Classification and docs.** Add `"MfaService.scala" -> 1` to `ExistenceNotLeakedRows.expectedForbiddenProducers`
with a comment in the HEL-1858 style, and extend the `forbidden-classification.md` credential-type row (or add an
adjacent row) naming `MfaService.requireSession` (1). Add one `CLAUDE.md` key-endpoint bullet for
`/api/auth/mfa` (session-only; `verify` public). This edits a different line from HEL-1991's `/api/tokens` edit.

**D6. The HEL-483 PAT-confirm audit test is rewritten, not deleted.** In
`AuditMutationInstrumentationRefreshSpec`, the PAT `POST /api/auth/mfa/enroll/confirm` now asserts `403` with
`MfaService.SessionRequiredMessage`, ZERO `auth.mfa.enable` audit rows for the user, and the pending secret still
unconfirmed (`user_mfa.enabled = false`, `verified_at` null); the test name is updated to say so. It then doubles as an
audit-side proof of "no audit event". It was not the only proof of PAT `source`/`actor_token_id` attribution on a
PAT-reachable path: `AuditMutationInstrumentationBatchAndActorSpec` "record the same dashboard update via a PAT bearer
with source=pat and the resolving token's id" (lines ~333-345) covers it on `PATCH /api/dashboards/:id` and stays
unmodified. MFA audit calls keep passing `tokenId = user.tokenId` (now always `None` behind the guard); no refactor.

## Risks / Trade-offs

- A PAT-driven automation that enrolled or disabled MFA stops working. None exists in this repo (premise check); a
  PAT holder managing MFA is exactly the threat. Mitigation: the `403` message says to sign in.
- Main was red (HEL-1991, duplicate V153); every Flyway-booting test (embedded Postgres included) fails until that fix
  is on main. Execution waits for `git ls-tree origin/main backend/src/main/resources/db/migration/ | grep -c V153`
  to print 1, then merges origin/main. No local workaround.
- File length: `MfaService.scala` 297 → ~310, `MfaRoutes.scala` 84 → ~100; new spec split if past ~400.

## Planner Notes

- Self-approved: D1 placement (precedent), D2 route ordering (stricter than HEL-1858, required by the AC wording),
  the message text, `status` included (AC says every route; no PAT caller found).
- No follow-ups identified at Planning.
