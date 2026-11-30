## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed from scratch: ticket.md, proposal.md, design.md, tasks.md and specs/dashboard-editor-grant-recheck/spec.md. I checked them against the live tree at b645cbfe46d85a0be32ceb8b2639a8040fd0db10 (worktree HEAD = main; only the change dir is untracked). The owner rulings (split-two; D1 may become one transaction) are binding and were not re-litigated.

### What I verified (with evidence)

**CR-1 (public-dashboard refusal answer): resolved, not just reworded.**
- D-1 now defines `NoAccessPublic` as a definite result, read in the same pass. A public grant is `grantee_id IS NULL`, `role = 'viewer'`, which matches `publicPred` in PanelRepository.scala:168-176. The "if needed" hedge is gone.
- Traced the mapping against the code:
  - `PanelRepository.findById` admits any caller to a panel on a public dashboard.
  - `AccessCheckerImpl.requireAccess` (AccessCheckerImpl.scala:51-88) looks up only the signed-in caller's named grant. With no named grant it returns `NotFound(notFoundMessage)`.
  - `PanelService.authorizeEditorOnDashboard` and `batchUpdate` pass `"Dashboard not found"` (PanelService.scala:247, 348).
  - So D1-D4 on a public dashboard answer `NotFound("Dashboard not found")`. D-4 maps `NoAccessPublic` to exactly that.
  - D5/D6 answer "Dashboard not found" either way, through `authorizeEditor` (PanelService.scala:289-299, DashboardContentsService.scala:139-151). So limiting the public race tests to D1-D4, as D-6 does, is correct.
- D-6 adds a public-dashboard revoke race test for D1, D2, D3 and D4.
- M5 (map `NoAccessPublic` like `NoAccess`) would turn those tests red.

**CR-2 (lock placement testable): resolved.**
- D-2 adds a NOWAIT probe that the racer runs on `superDb` before it revokes. The probe must fail with SQLSTATE 55P03. Probe targets:
  - the dashboard row for D3, D5 and D6;
  - the batch's panel rows for D4;
  - a panel row for D6.
- C3 is promoted as a standing constraint (tasks.md and workflow-state.md CONSTRAINTS).
- Checked against the actual locks:
  - `insertAndAppend` takes the dashboard row `.forUpdate` before `insert` (PanelLayoutPlacement.scala:47-51).
  - `batchUpdate` runs `lockInIdOrder` as `.forUpdate` on the panel rows (PanelMutationRepository.scala:146-151).
  - `replaceContents` calls `lockForDeletion`, which runs `hel1498_lock_panels` (`FOR UPDATE OF p`, V129:71), and then locks the dashboard `.forUpdate` (DashboardContentsOps.scala:63-64).
  - A `FOR UPDATE NOWAIT` from another session conflicts with each of these locks. Superuser status does not bypass row locks.
- Nothing earlier in these transactions takes the locks the probes target:
  - D3: before `insertAndAppend`, `duplicate` only reads the source row and sibling titles.
  - D6: nothing runs before `lockForDeletion`.
  - So M6 (D6's guard moved ahead of `lockForDeletion`; D3's guard moved ahead of `insertAndAppend`) would let the probe succeed and turn the test red. The mutation is sound.
- The "Honest limit" paragraph is gone. D1/D2 correctly get no probe (no lock taken).

**CR-3 (factual errors): resolved.**
- (a) The production construction is Main.scala:131-132 (`new DashboardRepository(ctx)`, `new PanelRepository(ctx)`). grep finds no other `new PanelRepository(` or `new DashboardRepository(` under backend/src/main. Task 3.5 names Main.scala and states what the grep must show.
- (b) The D2 bullet now says the existing single `withSystemContext` transaction is unchanged. The false Risks entry is removed.
- (c) The D1 cell now reads "up to 3 separate `withSystemContext` transactions (each an update plus a re-read)", which matches PanelRepository.scala:222-281. M4's wording is consistent with it.

**Round-1 non-blocking notes: all folded in.**
- `DashboardWriteAccessRevoked` extends `RuntimeException` and never IAE. That matches the `PipelineWriteAccessRevoked` precedent (PipelineWriteAccess.scala:25) and stays clear of PanelService.scala:338's IAE recover.
- D-4 orders the revoke match before the catch-all `.recover` in `PanelBatchWrites.updateValidated` (PanelBatchWrites.scala:61-66, re-read).
- Task 2.1 now places the guard calls behind a no-op `Enforced`. Task 2.2's red run is therefore bug-shaped ("racer FIRED and the write still landed"), and the probes already pass at that point.
- Racers run on `superDb`, never the write's pool.

**New-defect sweep:**
- Re-checked every production caller of the repository writes being changed: `batchUpdate`, `delete`, `duplicate`, `insertBatchPlaced`, `replaceContents`, `updateTitle`, `updateAppearance`, `replace`.
  - The only callers are PanelBatchWrites:51, PanelLifecycleWrites:46/54 and PanelPatchApplier:33/41/53, plus DashboardContentsService:98 for `replaceContents`.
  - `DashboardService.duplicate` calls `dashboardRepo.duplicate`, a different method that is out of scope.
  - `AssistantConversationService.updateTitle` is a different repository.
  - The signature changes the design implies (dashboard id and actor added) therefore touch only the named services.
- The seam shape matches merged precedent: a constructor parameter defaulting to `Enforced`, as in `OutputRepository`/`PipelineStepRepository` (`locks: PipelineDefinitionLocks = PipelineDefinitionLocks.Enforced`). The racer firing through `DBIO.from` matches `RaceLocks`.
- `resource_permissions` has no triggers and no FK to dashboards or panels. V16, V36 and V39 add only policies and indexes. A racer DELETE/UPDATE on another connection is not blocked by the write's row locks, so there is no deadlock.
- Refusal paths cannot emit audit events. Every `audit(...)` call in PanelService.update, PanelLifecycleWrites, PanelBatchWrites and DashboardContentsService sits on the success branch only.
- D1 collapse: today `applyConfig` patches the post-appearance re-read, and `replace` writes only config columns. Applying the config patch to the in-tx row after the title/appearance UPDATEs (D-3 step 5) is equivalent. The D-5 GUARD plus stop-and-escalate covers the one non-race failure mode.
- No placeholders, TBDs or deferred decisions that block implementation. Every AC is covered by tasks:
  - re-read inside the transaction after the lock: 2.1 / 3.3, plus C3;
  - red-first race test per path, failable by mutation: 2.2 / 4.1;
  - non-race behaviour unchanged, under GUARD tests: 1.1 / 1.2 / 4.2.
- The scope matches the ruling (D1-D6 only).

### Verdict: CONFIRM

### Non-blocking notes
- The spec says a refused write emits "no audit event", but no race test asserts it. It holds by construction today, since audit only fires on success. A one-line assertion, or a counting `auditFn` in one race spec, would pin it cheaply.
- D5: take the guard's dashboard id from the service's admitted `dashboardId` parameter, not `panels.head._1.dashboardId`. The two are equal today because `buildAllForCreate` sets it, but the admitted id is the one the check proved.
- The racer's probe has to catch the expected 55P03 and still go on to revoke. Record the probe outcome separately from `fired`, so a probe that throws something else cannot pass the test as "refused".
- D4's probe should cover every panel row in the batch, or at least the lowest id. `lockInIdOrder` takes them in id order, so a probe on one row suffices only if that row is definitely locked.
