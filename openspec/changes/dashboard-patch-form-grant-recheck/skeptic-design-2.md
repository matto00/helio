## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md and specs/dashboard-editor-grant-recheck/spec.md, against main e9969629ae50210b261f3af1202f6ef19dc6a4d8. The worktree has no commits beyond main. I read the code myself and did not rely on round 1's findings.

### Round 1 change requests: did the revisions land?

- **CR1 (V129/V137 bracket): addressed.** D-1 now specifies `REVOKE ALL ... FROM PUBLIC`, then the dynamic `GRANT EXECUTE ... TO current_user` before the re-own, then explicit `GRANT SELECT ON dashboards, resource_permissions TO helio_privileged`, then the CREATE / OWNER TO / REVOKE CREATE bracket. It also states `LANGUAGE sql`, `STABLE`, `SECURITY DEFINER`, `search_path` and `row_security = off`, and says the function is NOT PUBLIC-executable. I checked this against `V129__lock_panels_for_deletion.sql:75-93`, which has the same order. The conflicting "as `helio_can_access_dashboard` has it" phrase is gone.
- **CR2 (non-superuser V150 spec plus a mutation): addressed.** D-7 adds a V150 migration spec in the shape of `V137LockPipelinesMigrationSpec.scala:18-55`. I confirmed that spec runs Flyway as `helio_migration_test` NOSUPERUSER NOBYPASSRLS and asserts `prosecdef`, the owner and `has_function_privilege`. The new spec also calls the function under a third user's context. M11 covers it. Standing constraint C1 is recorded in tasks.md and workflow-state.md.
- **CR3 (form submit racing a dashboard DELETE): addressed.** D-6 item 4 states it, says it applies to the owner too, and says D7/D8 have no such change. I verified that last part: `DashboardFieldWriteOps.writeFields` already reads back `NotFound` on a deleted row, whether through a CAS miss or a 0-row rename. D-7 adds the RED race test for owner and editor, and M12 covers it.
- **Round 1 notes:** applied. `Reason.Other` is stated in D-5 (`FormSubmitErrorMasking.scala:25` passes it through unchanged). The M8 mechanism is stated, there is a note about M4, `DashboardGrantFixture` gets name/appearance, `writeCheck` defaults to `None` for `DatasetRowSubmitKeyRepositorySpec.scala:128`, and the D8 `findAllByDashboardId` caveat is in D-6.

### Fresh verification (ground truth)

- **Predicate and seam.** `DashboardWriteAccess.currentAction` and `DashboardWriteGuard` / `DashboardWriteSite` (six sites, `Enforced` → `requireAction`) match D-1/D-2. `RaceDashboardGuard` delegates to `DashboardWriteGuard.Enforced.require`, so the new dispatch reaches it. It disarms after one firing, so the CAS-retry test does need the minimal extension D-2 allows. `DashboardRepository` already takes `guard` (`DashboardRepository.scala:18-21`). `DataSourceRepository(ctx, locks = ...)` has a default-parameter slot to append to (`:25`). Main builds `new DataSourceRepository(ctx)` (`Main.scala:133`), and `DraftPreviewStandIns.scala:24` constructs one too.
- **RLS premise.** `V36:186-204`: `resource_permissions` is FORCE RLS, and a row is visible only to the dashboard owner or the named grantee. `V16`: `role CHECK IN ('viewer','editor')`, `grantee_id uuid`, `resource_id text`, which matches the `(text, uuid)` signature. `DataSourceService.ownerContext` and `appendFormRow` run the append as the form owner (`DataSourceService.scala:867-910`). The definer is needed.
- **Admission equivalence (non-race unchanged).** `AccessCheckerImpl.requireAccess` admits only the owner (`ownerResolver`) or a named grant (`findGrant` → Editor/Viewer). There is no tier, admin or token bypass. Every production caller of the changed paths runs that admission with the same `user` that becomes the guard actor:
  - `DashboardService.update` (`:208-230`), whose callers are the two routes and the patch-set Forward:44, Rollback:105 and UndoRestorers:65, all passing `user`;
  - `AutoLayoutService.authorizeEditor`;
  - `PanelService.submitForm` (`:121-135`).

  So with no concurrent change, the function's answer equals admission's answer, and the design introduces no non-race behaviour change. Harness note: the NOBYPASSRLS route harness `ApplyProposalSpecBase.scala:131` already grants `EXECUTE ON ALL FUNCTIONS`, so `DashboardLayoutConcurrencySpec` will not fail on the new non-PUBLIC function.
- **Placement.**
  - D7/D8: `writeFields` takes no lock before its first UPDATE. `withUserContext` = `(setUserVar andThen action).transactionally` (`DbContext`), so guard-first sits after the context switch and inside each attempt's transaction.
  - `LayoutCasRetry.run` calls `attempt` once per attempt, and both callers call `writeFields` inside the attempt (`DashboardWrites.scala:63`, `AutoLayoutService.scala:103`). Every retry therefore re-checks.
  - D9: `appendBuiltRowAction` runs `lockSource`, then the schema read, then the keyed `lookup`, then `appendFresh` (`DataSourceRepository.scala:779-794`). The guard goes between `lockSource` and the schema read.
- **Lane note (committed-revoke resend).** Verified at `PanelService.scala:121-133`: admission runs before `appendFormRow`, so only the race changes.
- **Refusal mapping (D-5).**
  - D7/D8: `Viewer` maps to 403 ViewOnly and everything else to 404 "Dashboard not found". This matches `DashboardService.update` and `AutoLayoutService`.
  - D9: `NoAccessPublic` maps to 404 "Dashboard not found", and `NoAccess`/`DashboardGone` map to 404 "Panel not found". This matches `findById` + `authorizeEditorOnDashboard` (`PanelService.scala:347-355`).
  - The file-attached `Success(Left)` branch removes the stored objects (`PanelFormFileSubmission.scala:62-66`).
- **Dashboard-DELETE racer feasibility.** Nothing on the delete path locks `data_sources`: there is no FK from panels, and the V122/V132 triggers touch `dashboards` and `dataset_rows` only. A `DELETE FROM dashboards` racer on `superDb` will not deadlock against D9's held `FOR UPDATE`.
- **Mutations.**
  - M6: a NOWAIT probe acquires the lock if the guard runs before `lockSource`.
  - M7: the plain predicate under form owner A cannot see editor B's grant.
  - M8: the attempt-2 `read.layoutVersion` differs from `initial`.
  - M10: the replay answers first, so the racer never fires.
  - M11: without the re-own, `row_security=off` on FORCE-RLS `resource_permissions` raises 42501, and the owner assertion fails.

  Each of these can fail.

### Verdict: REFUTE

The core design is sound and round 1's three CRs were applied properly. Two gaps remain. Both are small to fix, but both touch the owner's rules, so they must be settled before execution.

### Change Requests

1. **D-4/D-7: plan the existing direct test callers that the new required parameters break, and forbid the guard-skipping way out.** D-4 makes `appendFormRow` take `dashboardId` and says the check is "always `Some` from `appendFormRow`". D-3 adds `actor` and `site` to `writeFields`. Four existing specs call these directly, and the design names none of them:
   - `PatchSetUndoDatasetLaterWorkSpec.scala:193`: `appendFormRow(..., PanelId("p"), otherUser, owner.id)` expecting `isRight`. `otherUser` is never granted on `dash`.
   - `DatasetWriteSubmitLatencySpec.scala:171`: a random `PanelId`, no dashboard.
   - `DataSourceServiceDeniedPipelinesSpec.scala:232`: a random `PanelId`, no dashboard, `getOrElse(fail("expected Right"))`.
   - `DashboardLayoutRepairRlsSpec.scala:147`: `repo.writeFields(id, owner, None, Some(...), None, ...)`.

   Under the design as written, the first three would get `DashboardGone`/`NoAccess` and turn red. The two obvious ways to turn them green are (a) a default or `Option` on `appendFormRow`'s `dashboardId`, or `writeCheck = None` reachable from `appendFormRow`, which lets a production path skip the guard silently; or (b) quiet fixture edits. Required revision:
   - D-7 lists these four call sites.
   - It states that `appendFormRow(dashboardId)` and `writeFields(actor, site)` take no default that skips the check.
   - It states each spec's treatment. For example: seed a real dashboard, plus an editor grant for `otherUser` (which is what the test name "an editor submitted" already claims); pass the owner and `DashboardPatch` at `:147`. Each spec's assertions stay unchanged.
   - It requires `files-modified.md` to record these as semantics-driven fixture changes.
2. **D-6: state every race-only answer change on D9, not only "success → refusal".** With the guard placed between `lockSource` and everything else in `appendBuiltRowAction`, a caller revoked or downgraded in the race now gets the admission refusal instead of any of today's in-transaction answers:
   - `409` submit-key conflict (`lookup`, `KeyConflict`);
   - `400` field errors / generic mismatch (`appendFresh` → `FieldErrors`);
   - `400` row limit (`RowLimitExceeded`);
   - `404 Data source not found` (schema read `None`; D-4 mentions this one but D-6 does not).

   D-6 item 1 says only "instead of a successful write", and item 3 covers only the `200` replay. The owner rule requires every race-only answer change to be stated in the PR. Generalise item 1, or add an item, listing these. Also confirm that D7/D8 have no analogue: their 400s come from `LayoutPolicy.resolveOnLive` / `pack` before `writeFields`, so they are unchanged; say so.

### Non-blocking notes

- `DashboardWrites.applyUpdate` has no user parameter today (`DashboardWrites.scala:40-45`). To pass `actor` into `writeFields`, both `applyUpdate` and `DashboardService.update` (`:222`, `:228`) must thread `user`. Round 1's note led to `DashboardService` being dropped from proposal.md Impact, but it does change (threading only). Add it back, and mention `applyUpdate`'s new parameter in D-3.
- The spec delta's form-submit revoke scenario says "the route's existing 404". That is accurate but covers two bodies (`Panel not found` private, `Dashboard not found` public). D-5 is precise, so leaving the spec wording as is is acceptable.
- CAS-retry test: `RaceDashboardGuard.arm` sets `firedFlag = false`. If the executor re-arms from inside the first racer, the first firing's flag is lost. The "asserts both firings" claim needs the harness extension, or a counter local to the test, rather than re-arming.
