## Standing Constraints

## 0. Preconditions

- [x] 0.1 (done by the orchestrator: HEL-1991 PR #1391 merged; origin/main merged into the branch, V153 count 1) Wait until `git ls-tree origin/main backend/src/main/resources/db/migration/ | grep -c V153` prints 1 (HEL-1991 on main), then `git merge origin/main` into the branch. No local migration rename, no flyway repair.
- [x] 0.2 Read the driver brief (`/home/matt/Development/helio/.concertino/scratch/HEL-1995/driver-brief.md`), `CONTRIBUTING.md`, `MISTAKES.md`, and the `.concertino/laws/` files.

## 1. Red first

- [x] 1.1 Write `MfaSessionOnlyRoutesSpec` (design.md D4) through the full `ApiRoutes` tree: real users, a real PAT minted through the session `POST /api/tokens`, before/after DB snapshots of `user_mfa`, `mfa_backup_codes` and the user's audit events; every case in D4 (five routes, valid TOTP, valid backup code, pending secret, un-enrolled, malformed bodies, scoped PAT on `disable`, session parity).
  Also: a PAT `GET /api/auth/mfa/` (trailing slash) case; and a PAT wrong-method case on one matched path whose expected status is whatever the UNMODIFIED code returns in the red run (do not assume 405; if it differs, correct design.md D2's sentence, never the routing).
- [x] 1.2 Add the direct `MfaService` check (PAT user → `Forbidden`, no repository call) so the service guard is independently failable.
- [x] 1.3 Rewrite the HEL-483 test in `AuditMutationInstrumentationRefreshSpec` per design.md D6 (PAT confirm → `403`, zero `auth.mfa.enable` rows, pending secret unconfirmed; renamed).
- [x] 1.4 Run 1.1, 1.2 and 1.3 against the unmodified code; save the red output as `.txt` evidence and commit it before any implementation code. (The scoped-PAT `disable` case is green in the red run by design, design.md D3.)

## 2. Implementation

- [x] 2.1 `MfaService`: add `SessionRequiredMessage` and `requireSession(user)` (single `ServiceError.Forbidden` producer); check it first in `status`, `startEnrollment`, `confirmEnrollment`, `regenerateBackupCodes`, `disable` (design.md D1).
- [x] 2.2 `MfaRoutes.authenticatedRoutes`: run `requireSession` inside each matched route before `entity(as[...])` via `ServiceResponse.runWith` (design.md D2); `verifyRoute` untouched.
- [x] 2.3 Run `ExistenceNotLeakedRoutesSpec` red (pin mismatch), then add `"MfaService.scala" -> 1` to `ExistenceNotLeakedRows.expectedForbiddenProducers` and the matching `forbidden-classification.md` entry together; run it green.

## 3. Verification

- [x] 3.1 New specs and the rewritten HEL-483 test green; existing `MfaApiRoutesSpec`, `MfaServiceSpec`, `ApiTokenSessionOnlySpec`, the `LoginLockout*` specs (session-parity guard: they enable MFA through the session routes), the `GoogleOAuth*` specs, `PublicRouteOwnerIdLeakApiSpec`, `AuditMutationInstrumentationBatchAndActorSpec` and `ExistenceNotLeakedRoutesSpec` green unmodified (except the pin).
- [x] 3.2 Mutations m1-m3 plus the service-guard mutation from design.md D4, each recorded red then reverted.
- [x] 3.3 Re-run `grep -rln "auth/mfa\|MfaService" backend/src/test` and save it as evidence; run every listed spec plus shards covering `com.helio.api.routes.auth`, `com.helio.api.http`, `com.helio.services.auth` and `com.helio.api.AuditMutationInstrumentation*`, each under the Bash timeout.

## 4. Docs

- [x] 4.1 `CLAUDE.md`: one key-endpoint bullet for the authenticated `/api/auth/mfa` routes (session-only, PAT `403`, nothing written; `verify` public). Do not touch the `/api/tokens` line.
