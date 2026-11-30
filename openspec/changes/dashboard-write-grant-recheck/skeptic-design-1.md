## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/dashboard-editor-grant-recheck/spec.md, workflow-state.md (C1/C2) in the change dir, against the live tree at b645cbfe46d85a0be32ceb8b2639a8040fd0db10 (worktree HEAD = main). Owner rulings (split-two; D1 single transaction) were taken as binding and not re-litigated.

### What I verified (with evidence)

**Call sites, transactions and locks in the D-table match the code:**
- D1: `PanelPatchApplier.apply` (PanelPatchApplier.scala:24-68) does `findByIdInternal`, then `updateTitle` / `updateAppearance` / `replace` (PanelRepository.scala:222-281). Each is its own `withSystemContext` call, so up to 3 separate transactions, and no lock is taken. Correct.
- D2: `PanelLifecycleWrites.deleteRow` -> `PanelRepository.delete` (PanelRepository.scala:234-247): DELETE ... RETURNING dashboard_id, then the `last_updated` bump. No lock. Correct. One factual error, see CR-3.
- D3: `PanelMutationOps.duplicate` (PanelMutationRepository.scala:38-83) reads the source in the transaction, then `PanelLayoutPlacement.insertAndAppend`, which takes the dashboard row `FOR UPDATE` before running `insert` (PanelLayoutPlacement.scala:222-240). Composing `guard andThen (table += newRow)` as the `insert` argument puts the guard after the lock and before the insert, and leaves single create untouched. Correct.
- D4: `batchUpdate` (PanelMutationRepository.scala:90-155) runs `lockInIdOrder` (`FOR UPDATE` in id order) before the item loop, all in one `.transactionally`. A guard between the two is after the lock. Correct.
- D5: `insertBatchPlaced` (PanelMutationRepository.scala:170-179) uses the same `insertAndAppend` shape. Correct.
- D6: `replaceContents` (DashboardContentsOps.scala:51-76) runs `PanelRowLocks.lockForDeletion`, then the dashboard `FOR UPDATE`, then the `None`/`Some` branch. A guard inside `Some`, before `deleteAction`, comes after both locks. Correct.
- Admission column: matches PanelService.scala:200-261, 273-314, 316-351 and DashboardContentsService.scala:139-151.

**No other production caller of these writes.** I grepped for every repository write named above. Callers are only `PanelPatchApplier`, `PanelLifecycleWrites`, `PanelBatchWrites` and `DashboardContentsService`. Patch-set apply, rollback and undo reach panels only through `panelService.update/delete/create` (PatchSetApplyForward.scala:33-39, PatchSetApplyRollback.scala:75-89, PatchSetUndoRestorers.scala:37-52/185, PatchSetUndoService.scala:114). So the inheritance claim holds.

**Editor-reachable panel routes are all named.** PanelRoutes.scala:66-143 has updateBatch, batch, create, delete, patch, duplicate, submit and form-schema (a read). Auto-layout, dashboard PATCH and submit are HEL-1898. I found no further editor-reachable write on the RLS-bypassing connection beyond the HEL-1882 enumeration.

**D-4 mapping (traced, not taken on trust):**
- `PanelRepository.findById` (lines 145-186) evaluates `publicPred` for every caller, signed-in or not.
- `AccessCheckerImpl.requireAccess` (lines 51-88) looks up only the caller's named grant.
- So a revoked editor on a **public** dashboard passes `findById` and then gets `NotFound("Dashboard not found")`. On a private dashboard the same caller gets `NotFound("Panel not found")` (D1-D3), or `"Panel '<first id>' not found"` (D4, `collectFirst` in request order).
- D5 and D6 give `"Dashboard not found"` either way.
- Viewer gives `Forbidden(DashboardAccessMessages.ViewOnly)` everywhere.
- The design's mapping is right. But the public/private distinction is certain on today's code, not conditional, and no race test exercises it (CR-1).

**Lock order and deadlock risk:**
- The guard does plain SELECTs on `dashboards` and `resource_permissions` and takes no row locks, so the V122/V129 panels-then-dashboards order is unchanged.
- The racer targets `resource_permissions`. Its only FK is `grantee_id -> users` (V16__resource_permissions.sql:5), and no migration defines a trigger on it. So a racer on a separate connection is never blocked by the write's dashboard or panel row locks: no deadlock.
- Under READ COMMITTED, the guard's statement takes a new snapshot after the racer commits, so the revoke is visible.

**Non-race behaviour changes:**
- D1 collapse: `PanelUpdateValidation.validate` (line 32) already dry-applies `PanelConfigCodec.applyConfigPatch` via `patchedConfigOf` (PanelBindingChecks.scala:95-99). A config that fails at apply time is therefore refused before any write unless the row changed in between, which is a race. The D-5 GUARDs plus the stop-and-escalate rule are an adequate proof plan.
- D2: no behaviour change (see CR-3 for the wording).

**Mutations:**
- M1, M2 (per path), M3 and M4 each make a race test red.
- The "assert the racer fired" rule closes the vacuous-pass hole for M2.
- Two gaps remain: CR-1 (public mapping) and CR-2 (guard placed before the lock).

**Production wiring:** `PanelRepository` and `DashboardRepository` are constructed in production at Main.scala:131-132, not in ApiRoutes (grep finds no `new PanelRepository(` or `new DashboardRepository(` under api/). See CR-3.

### Verdict: REFUTE

The design is close and structurally sound. Three specific revisions are needed. Two are test-coverage gaps where an AC or spec clause could be broken with every planned test still green. One is factual errors that would mis-instruct the executor.

### Change Requests

1. **The public-dashboard refusal answer has no race test or mutation.**
   - Spec scenario "Editor grant revoked between admission and write" requires the *same body* the route gives when the revoke lands first. For D1-D4 on a public dashboard, that body is `NotFound("Dashboard not found")`, not the panel-not-found message (PanelRepository.scala:170-183 plus AccessCheckerImpl.scala:70-79).
   - D-6 asks for revoke-first GUARDs on public dashboards, but its race tests do not name a public-dashboard variant. A mapping that sends every `NoAccess` to the private message would pass every planned test.
   - Required:
     - (a) Make D-1/D-4 definite: the predicate returns a distinct result, for example `NoAccessPublic`, read in the same query, when a public grant exists (`grantee_id IS NULL`, `role = 'viewer'`). Drop the "if an exact match needs to know" hedge, because the code already shows it is needed.
     - (b) Add a public-dashboard revoke race test for D1, D2, D3 and D4, asserting the exact `ServiceError`.
     - (c) Add mutation M5: map `NoAccessPublic` like `NoAccess`. The public race tests must go red. Record it in `evidence/mutations/M5.txt`.

2. **"After any lock it already takes" (an AC and a spec SHALL) is testable, and the design wrongly says it is not.**
   - D-2's "Honest limit" leaves this to code review. The racer already runs on a separate connection inside the guard, so it can probe the lock directly:
     - for D3, D5 and D6: `SELECT 1 FROM dashboards WHERE id = ? FOR UPDATE NOWAIT`;
     - for D4: the same on the batch's panel rows;
     - for D6: also a panel row of the dashboard.
   - Each probe must fail with SQLSTATE `55P03` (lock_not_available). That proves the write's transaction already holds the lock when the guard runs.
   - Required:
     - (a) Add that probe to the D3-D6 race tests, or as an option on `RaceDashboardGuard.arm`.
     - (b) Add mutation M6: move one path's guard before its lock, for example D6's guard ahead of `lockForDeletion`. The probe must go red. Record it.
     - (c) Replace the "Honest limit" paragraph. D1 and D2 take no lock, so they need no probe.

3. **Correct three factual errors so the executor is not mis-instructed.**
   - (a) Task 3.5 and proposal Impact say to wire `DashboardWriteGuard.Enforced` "in ApiRoutes". The production construction is Main.scala:131-132 (`new DashboardRepository(ctx)`, `new PanelRepository(ctx)`), and ApiRoutes constructs neither. Name Main.scala. Because the parameter defaults to `Enforced`, also state what task 3.5's grep must show there.
   - (b) The D-3 D2 bullet ("Today's DBIO is not explicitly transactional, so this makes it explicit") and the Risks entry "[D2 made explicitly transactional]" are wrong. `DbContext.withSystemContext` is `privilegedDb.run(action.transactionally)` (DbContext.scala:63-64), so D2 is already one transaction. Say that it is unchanged.
   - (c) The D-table's D1 cell says "auto-commit statements". Each step is its own `withSystemContext` transaction (a read plus an update plus a re-read), not an auto-commit statement. Fix the wording so M4 ("three separate transactions") matches the table.

### Non-blocking notes

- **D4 catch-all recover.** `PanelBatchWrites.updateValidated` ends in `.recover { case ex => ... BadRequest("Batch update failed") }` (PanelBatchWrites.scala:61-66), which would turn `DashboardWriteAccessRevoked` into a 400. The mapping must match the revoke before that catch-all. Likewise, `DashboardWriteAccessRevoked` must not extend `IllegalArgumentException`, or PanelService.scala:338's `.recover` would turn D1 into a 400. The exact-`ServiceError` race assertions would catch both, but naming them in D-4 saves a cycle.
- **Task 2.2's red run.** It is red only because "the racer has not fired": guard calls are not placed until 3.2/3.3, and 2.1's `Enforced` is a no-op. That proves the seam is unplaced, not that a landed revoke lets the write through. That proof comes from M1 (racer fires, check ignored, write lands). Either place the guard calls behind the no-op `Enforced` in phase 2, so the committed red-run shows "racer fired, write landed", or say in 2.2 that M1 is the bug-shaped red.
- **Racer connection pool.** The racer must not draw from the privileged pool the write is holding, or a 1-connection test pool will hang. HEL-1882's `RaceLocks` uses an externally supplied Future. Make sure `RaceDashboardGuard` racers use the superuser connection the design names.
- **D2 and D3 dashboard id.** Taking the guard's dashboard id from the admitted panel (D2) or from the in-transaction source row (D3) is sound: no code path moves a panel between dashboards. `replaceContents` mints new ids.
