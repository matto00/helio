## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: db0fa29e305a284efaa0fdfec2f9ac83cd04ab9c. Base was resolved live with resolve-review-base.sh: 74500902eeabe44a9c37c364fdc9b545434f459a, which is origin/main HEAD, so the branch already contains main, including the HEL-1991 V154 renumber.
Commits: 662271a6f (red tests and evidence), db0fa29e3 (implementation).

### Phase 1: Spec Review — PASS
- AC1 (every authenticated `/api/auth/mfa/*` route returns 403 to a PAT and changes nothing): met. All five routes refuse.
  - `MfaRoutes.sessionOnly` runs inside each method directive and before `entity(as[...])`.
  - `MfaService.requireSession` runs first in `status`, `startEnrollment`, `confirmEnrollment`, `regenerateBackupCodes` and `disable`, before `requireCurrentAuth` or any repository call.
  - `MfaSessionOnlyRoutesSpec` compares before and after snapshots of the full `user_mfa` and `mfa_backup_codes` rows (`row::text`, so `last_used_step` and `used_at` are included) and of `audit_events`.
  - The cases covered are valid TOTP, valid unused backup code, pending secret, un-enrolled user, enabled user on enroll, status with and without a trailing slash, malformed and wrong-shape bodies, and a scoped PAT.
- AC2 (a session caller behaves exactly as today): met. The session parity case is green, and the existing `MfaApiRoutesSpec`, `MfaServiceSpec`, LoginLockout, GoogleOAuth and AuditMutationInstrumentation specs are green with only the planned changes (the HEL-483 test was rewritten per D6).
- AC3 (tested through the real routes, red first): met. The tests use the full `ApiRoutes` tree and mint a real PAT through `POST /api/tokens`. I reproduced the red result myself (see Phase 2).
- No AC was reinterpreted. All tasks are checked and match the diff. No scope creep: the public `verify` route is untouched, there is no migration and the `/api/tokens` CLAUDE.md line is untouched.
- The pin in `ExistenceNotLeakedRows` (`"MfaService.scala" -> 1`) and the `forbidden-classification.md` row were updated together, as the brief requires.
- No other main-code caller of the five MfaService methods exists (grep), so no regression path exists outside the routes.
- `workflow-state.md` CONSTRAINTS is empty. The driver-brief constraints that apply to this diff are honoured: no migration, CLAUDE.md `/api/tokens` line untouched, no secret printed in evidence, red `.txt` committed before the implementation.

### Phase 2: Code Review — PASS
Gates I ran myself. The change is backend-only, so the frontend gates do not apply.
- `npm run check:scala-quality`: passed. The selftest reported 105 passed. The only output was informational soft-budget warnings: `MfaService.scala` is 318 lines, which is under the 400-line limit, and no new file is over budget.
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.auth.* com.helio.services.auth.* com.helio.api.AuditMutationInstrumentation* com.helio.api.ApiTokenSessionOnlySpec com.helio.api.routes.dashboards.PublicRouteOwnerIdLeakApiSpec"`: 315 succeeded, 0 failed, 1 canceled, 34 suites, 0 aborted.
  - I identified the canceled test. It is `LoginTimingMeasurementSpec` "be indistinguishable across unknown / wrong password / Google-only ...", which is `assume(enabled, "set HELIO_LOGIN_TIMING=1 ...")`. It is opt-in by design and unrelated to this diff, so the executor's "unidentified" canceled test is now explained.
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.http.*"`: 215 succeeded, 0 failed, 0 canceled, 12 suites. This includes `ExistenceNotLeakedRoutesSpec` "pin the per-file count of ServiceError.Forbidden producers".
- Red-claim check: I ran a throwaway `git worktree add --detach` at 662271a6f (red tests on unmodified main code) under the lane scratch directory, ran `MfaSessionOnlyRoutesSpec` and `AuditMutationInstrumentationRefreshSpec` there, then removed the worktree.
  - Result: 11 failed, 11 succeeded. This matches `evidence/red-run.txt` exactly: PAT 204/200/409/400 where 403 was expected, and the direct service check `false was not equal to true`.
  - The three tests green by design (wrong-method 405, scoped PAT refused by `confineScopedToken`, session parity) were also green there, as the evidence says.
- Shard choice: the diff touches only MfaService/MfaRoutes, the shared `MfaApiRoutesSupport` (whose only users are `MfaApiRoutesSpec` and `MfaSessionOnlyRoutesSpec`, both in shard 1), the HEL-483 audit spec and the Forbidden pin (shard 2). No other backend package is reachable from the diff, so I did not run the full `testFull`.
- The `MfaApiRoutesSupport` wiring addition (a real `ApiTokenRepository` and `AuditEventRepository`) is verified harmless: `MfaApiRoutesSpec` is green with it.
- Mutations (`evidence/mutations.txt`, m1 to m4) are a claim I did not re-execute. They are consistent with the code structure: m1 only affects the malformed-body case because the service guard covers well-formed bodies, and m4 is masked through the routes and caught only by the direct service check. Each guard is therefore independently failable.
- Checklist:
  - Code quality: imports at the top of the file, no inline FQNs, files under the limit.
  - DRY: one `requireSession` producer, reused by the route through `ServiceResponse.runWith`.
  - Readable and modular.
  - Type safety: no escape hatches.
  - Security: the guard is decided from the credential type only, so there is no MFA-state oracle.
  - Error handling: uses the existing `ServiceResponse` 403 path.
  - Tests are meaningful, there is no dead code and nothing is over-engineered.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed. The spec delta sits under `openspec/changes/`, and the change is backend-only.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The new `CLAUDE.md` bullet and `proposal.md` ("What Changes") both say a PAT caller "(scoped or not)" gets 403 with "Managing MFA requires signing in". A scoped PAT is actually refused earlier by `AuthDirectives.confineScopedToken` with `ErrorResponse("Forbidden")`, as design.md D3 and the scoped-PAT test, which does not assert the message, both acknowledge. Suggest wording such as: "a PAT caller gets 403 ('Managing MFA requires signing in'; a scoped PAT is refused earlier by the scope check)". The spec delta's wording ("403 with an ErrorResponse body") is accurate as written.
- `MfaSessionOnlyRoutesSpec.snapshot` (`Thread.sleep(300)`) and the rewritten HEL-483 test (`Thread.sleep(500)`) rely on a fixed wait for fire-and-forget audit writes in a negative assertion. This is acceptable here because the guard runs before any audit call and the red run proves the status assertion first, but a fixed sleep is a weak absence check if it is reused elsewhere.
