## Context

See proposal.md (Why). In scope: D1–D6 from `.concertino/runs/HEL-1882/evidence/editor-write-enumeration-hel1882.md`. Each path is re-derived below against main b645cbfe4. Owner rulings of 2026-11-30:
- (1) split-two. D7/D8/D9 are HEL-1898.
- (2) D1 may become one transaction. Any non-race behaviour change is escalated with options before it is built.

| Path | Route → write | Today's tx / lock | Admission (PanelService / DashboardContentsService) |
|---|---|---|---|
| D1 | `PATCH /api/panels/:id` → `PanelPatchApplier.apply` → `PanelRepository.updateTitle`, `updateAppearance`, `replace` | `findByIdInternal` read, then up to 3 separate `withSystemContext` transactions (each an update plus a re-read); no lock | `findById(panel, user)` (sharing-aware) → `authorizeEditorOnDashboard` |
| D2 | `DELETE /api/panels/:id` → `PanelLifecycleWrites.deleteRow` → `PanelRepository.delete` | one privileged transaction (`withSystemContext` wraps `.transactionally`, DbContext.scala:63-64): DELETE … RETURNING dashboard_id, then UPDATE dashboards.last_updated; no explicit lock | same as D1 |
| D3 | `POST /api/panels/:id/duplicate` → `PanelMutationOps.duplicate` | privileged tx; `PanelLayoutPlacement.insertAndAppend` takes the dashboard `FOR UPDATE` before the insert | same as D1 |
| D4 | `POST /api/panels/updateBatch` → `PanelBatchWrites.updateValidated` → `PanelMutationOps.batchUpdate` | privileged tx; panel rows `FOR UPDATE` in id order (HEL-1498) | `findById` per item → `requireAccess` on the one dashboard |
| D5 | `POST /api/panels/batch` → `PanelBatchWrites.createValidated` → `PanelMutationOps.insertBatchPlaced` | privileged tx; `insertAndAppend` dashboard `FOR UPDATE` | `PanelService.authorizeEditor` (findById dashboard → requireAccess) |
| D6 | `PUT /api/dashboards/:id/contents` → `DashboardContentsOps.replaceContents` | privileged tx; `PanelRowLocks.lockForDeletion`, then dashboard `FOR UPDATE` | `DashboardContentsService.authorizeEditor` |

Patch-set apply/rollback/undo reach panels only through `PanelService.update/delete/create` (`PatchSetApplyForward`, `PatchSetApplyRollback`, `PatchSetUndoRestorers`). No other production caller invokes the repository writes above directly (grep on main).

## Goals / Non-Goals

**Goals:**
- One reusable dashboard write-access predicate.
- One race seam that every covered path shares.
- A red-first race test per path (revoke and downgrade), each failable by mutation.
- GUARD tests pinning today's non-race answers.

**Non-Goals:**
- D7/D8/D9 (HEL-1898).
- Closing the residual window after the re-check read. The convention is the same plain read as HEL-1707/1882 (`PipelineWriteAccess` scaladoc): a revoke committing after the read still lets that one write land. Decided, not deferred.
- Any new lock. Any change to lock order.
- Single panel create (RLS already re-checks).
- Any migration.

## Decisions

### D-1 Predicate: `DashboardWriteAccess` (new, `infrastructure/persistence/dashboards`)
Mirrors `PipelineWriteAccess`. `currentAction(dashboardId, userId): DBIO[DashboardAccess]` reads `dashboards.owner_id`, then the caller's named `resource_permissions` row (`resource_type = 'dashboard'`, `grantee_id = caller`).

Explicit predicates only. Never RLS or the user GUC: it runs on the privileged connection.

Results:
- `Owner`
- `Editor`
- `Viewer`
- `NoAccessPublic`: no named grant, but the dashboard has a public grant (`grantee_id IS NULL`, role `viewer`), read in the same pass.
- `NoAccess`: no named grant and no public grant.
- `DashboardGone`

A public grant never admits a write. Today's admission does not admit one either: `AccessCheckerImpl.requireAccess` looks up the caller's named grant only. `NoAccessPublic` exists only so the refusal reproduces today's body (D-4). Today, `PanelRepository.findById` (145-186) admits any caller to a public dashboard's panel, and `requireAccess` then answers `"Dashboard not found"`.

`requireAction(dashboardId, actor)` fails the DBIO with `DashboardWriteAccessRevoked(access)` unless the result is `Owner` or `Editor`. The failed DBIO rolls the transaction back. `DashboardWriteAccessRevoked` extends `RuntimeException` and **never** `IllegalArgumentException`, because PanelService.scala:338's `.recover` maps IAE to `400`.

*Alternatives considered:*
- Reuse `PipelineWriteAccess` with a resource-type parameter. Rejected: different owner table, different result types, and the HEL-1882 code is merged and stable.
- Rely on RLS by switching to `withUserContext(caller)`. Rejected: the panels_delete/insert policies differ from today's editor admission rule (owner-only delete, per the enumeration), so that would change non-race behaviour.

### D-2 Race seam: `DashboardWriteGuard` (injected)
A small trait, `DashboardWriteGuard { def require(site: DashboardWriteSite, dashboardId: String, actor: AuthenticatedUser): DBIO[Unit] }`.
- Production object `DashboardWriteGuard.Enforced` delegates to `DashboardWriteAccess.requireAction`.
- `DashboardWriteSite` is a sealed enum: `PanelPatch | PanelDelete | PanelDuplicate | PanelBatchUpdate | PanelBatchCreate | ContentsReplace`. It names the call site for tests and logs.
- `PanelRepository` and `DashboardRepository` take it as a constructor parameter defaulting to `Enforced`. About 171 construction sites exist, so they stay untouched; production construction at `Main.scala:131-132` passes `DashboardWriteGuard.Enforced` explicitly.
- Test support adds `RaceDashboardGuard` (mirrors HEL-1707's `RaceLocks`). `arm(site)(racer)` runs the armed racer once, on a separate superuser connection, awaited via `DBIO.from`, immediately before delegating to `Enforced`. It also records that it fired, and every race test asserts that it did, so a test cannot pass vacuously.

The racer deletes or downgrades the `resource_permissions` row. That table has no foreign key to `dashboards`/`panels`, so the racer is never blocked by the write's own row locks, and it can fire after those locks with no deadlock.

*Why the seam is the guard call itself:* a covered path that never calls the guard never fires the racer. The grant then stays intact and the write lands, so that path's race test goes red. Removing a guard call therefore fails a test (mutation M2 below).

*Lock placement is tested, not reviewed (skeptic CR-2).* `RaceDashboardGuard.arm` takes an optional lock probe that the racer runs on its own superuser connection before revoking:
- `SELECT 1 FROM dashboards WHERE id = ? FOR UPDATE NOWAIT` for D3, D5 and D6;
- the same on the batch's panel rows for D4;
- for D6, also on one existing panel row of the dashboard (`lockForDeletion`).

The probe must fail with SQLSTATE `55P03` (lock_not_available). That proves the write's transaction already holds the lock when the guard runs. A probe that succeeds fails the test. D1 and D2 take no lock and get no probe. Mutation M6 moves a guard ahead of its lock and must turn the probe red.

Racers always run on the spec's superuser connection (`superDb`), never on the privileged pool the write holds, so a small test pool cannot hang.

### D-3 Placement per path (all on the privileged connection, inside the write's single transaction)
- **D1:** `PanelPatchApplier` keeps validation unchanged, but writes through one new repository method, `applyPatch(panelId, dashboardId, actor, title?, appearance?, configPatch?, now)`. One `.transactionally` DBIO:
  1. guard;
  2. read the row;
  3. title UPDATE;
  4. appearance UPDATE;
  5. config: `PanelConfigCodec.applyConfigPatch` on the in-tx row, then UPDATE;
  6. re-read.

  A codec `Left` fails the tx with `IllegalArgumentException`, which keeps the existing `.recover` → `400`. No new lock.

  `updateTitle`/`updateAppearance`/`replace` stay for their other callers, if any. The executor greps and deletes any left with zero callers.
- **D2:** guard first, then the existing DELETE … RETURNING and the `last_updated` bump. This is the same single transaction `withSystemContext` already runs; nothing about it changes except the guard. The dashboard id comes from the service's admitted panel (panels never change dashboard). No new lock.
- **D3:** guard composed as `guard andThen (table += newRow)` as the `insert` argument of `insertAndAppend`, so it runs after the dashboard `FOR UPDATE` and before the insert. `insertAndAppend` itself is not changed, which keeps single create untouched.
- **D4:** guard after `lockInIdOrder`, before the item loop. Dashboard id is the one dashboard the service admitted.
- **D5:** same composition as D3, with `guard andThen inserts`.
- **D6:** guard after the dashboard `FOR UPDATE` read and its `Some` branch, before `deleteAction`. A `None` keeps today's `None` → 404.

### D-4 Refusal mapping: answer what admission answers once the change has landed
`DashboardWriteAccessRevoked(access)` is recovered in the service method that called the write, so patch-set callers receive a `Left`, never a 500:
- `Viewer` → `ServiceError.Forbidden(DashboardAccessMessages.ViewOnly)` on every path.
- `NoAccessPublic` → `NotFound("Dashboard not found")` on every path. On a public dashboard, `findById` still returns the panel and `requireAccess` refuses.
- `NoAccess` / `DashboardGone` → the route's first not-found:
  - D1/D2/D3: `NotFound("Panel not found")`;
  - D4: `NotFound("Panel '<first id in request order>' not found")`;
  - D5/D6: `NotFound("Dashboard not found")`.

Ordering: in `PanelBatchWrites.updateValidated` the revoke case must be matched before the catch-all `.recover { case ex => BadRequest("Batch update failed") }` (PanelBatchWrites.scala:61-66). In `PanelService.update` it must be matched alongside, not inside, the IAE recover.

**Rule:** the executor first pins every one of these with GUARD tests on main (revoke-first and downgrade-first, private and public dashboard). The mapping must reproduce exactly what the GUARDs show. If any GUARD shows an answer this mapping cannot reproduce without changing a non-race response, the executor stops and escalates with options (ruling 2).

### D-5 D1 single transaction: non-race equivalence must be proved, not assumed
Today a PATCH whose config fails at apply time would already have committed its title/appearance. `PanelBindingChecks` dry-applies the config patch during validation, so such a request is expected to be refused (`400`) before any write. That would make the collapse race-only.

Before any implementation, the executor writes GUARD tests that must be green on main:
- a PATCH with valid title + invalid config → `400`, and the title is stored or unchanged, whichever main does;
- the PATCH happy path with all three fields → the same response body and row as main.

If the first GUARD shows main commits the title before the `400`, that is a non-race change: stop and escalate.

### D-6 Tests
New specs live under `backend/src/test/scala/com/helio/services/panels/` and `.../services/dashboards/`, following HEL-1882's `*GrantRecheckSpec` shape.

Each path gets these tests:
- **RED race test, revoke.** The editor's write is admitted, the armed racer deletes the grant, and the write is refused with D-4's answer. The test asserts the racer fired and that the panel, layout, `layout_version` and `last_updated` rows are unchanged.
- **RED race test, downgrade to viewer.** Same as above, with the `403` view-only answer.
- **RED race test, revoke on a public dashboard (D1, D2, D3, D4).** The dashboard also carries a public viewer grant. Expected answer: `NotFound("Dashboard not found")`.
- **Lock probe (D3, D4, D5, D6).** Every race test of that path arms the NOWAIT probe described in D-2.
- **GUARDs, green on main:**
  - revoke-first and downgrade-first through the real route (status and body);
  - an owner happy path;
  - an unchanged-editor happy path.

D1 also gets a three-field race test, and the D-5 GUARDs. For D4, the race test covers a two-panel batch, and the panel rows must be unchanged.

Patch-set inheritance: one spec drives a patch-set apply of a panel update (or undo of a panel create) with the guard armed. It records the outcome the same way as HEL-1882's `patchset-refusal-outcomes.txt` (an evidence file): the edit is refused with no write, and whatever the existing rollback does is reported, not changed.

Mutations, each recorded with its red output in `.concertino/runs/HEL-1889/evidence/mutations/`:
- **M1:** `Enforced` ignores the result and returns `()`. Every race test goes red.
- **M2 (one per path):** delete that path's guard call. That path's race tests go red.
- **M3:** map `Viewer` to not-found. The downgrade tests go red.
- **M5:** map `NoAccessPublic` like `NoAccess`. The public-dashboard race tests go red.
- **M6:** move D6's guard ahead of `lockForDeletion`, and separately D3's guard ahead of `insertAndAppend`. The lock probe goes red.
- **M4:** revert D1 to three separate transactions, with the guard only in the last (config) one. Title and appearance then commit before the refusal, so the three-field race test goes red on its "title/appearance unchanged" assertion. This proves the test depends on the single transaction.

Full spec files run:
- each new spec;
- the touched existing specs: `PanelBatchCreateSpec`, `PanelDeleteLayoutStrip*`, `PanelContentOwnershipSpec`, the D6 contents specs (`DashboardContents*`, `ReplaceContentsLayoutRaceSpec`), `PanelWriterLockOrderRaceSpec`, `DashboardDeleteRacesPanelDeleteSpec`, the patch-set apply/undo route specs;
- `ExistenceNotLeakedRoutesSpec` (new Forbidden producers, HEL-1888).

## Risks / Trade-offs

- [Residual window after the plain read] → Accepted convention (HEL-1707/1882). Documented in the predicate's scaladoc.
- [D1 collapse changes a failure mode] → D-5 GUARDs first, and an escalation if they show a difference.
- [Guard reads inside lock-ordered transactions] → The guard does plain SELECTs on `dashboards` and `resource_permissions` and takes no row locks. The HEL-1575/V122/V129 panels-then-dashboards order is unchanged. Run `DashboardDeleteRacesPanelDeleteSpec` and `PanelWriterLockOrderRaceSpec`.
- [New Forbidden producers could leak existence] → Forbidden is returned only to a caller holding a viewer grant, who can already see the dashboard. Run `ExistenceNotLeakedRoutesSpec`.
- [Patch-set rollback after a mid-apply revoke cannot write either] → Inherited; the rollback is refused for the same reason. Reported in evidence, not changed (it matches HEL-1882's handling).

## Migration Plan

No migration. Rollback is a plain revert.
