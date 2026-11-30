## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `a4b19d8bdf4088bb19df2d821722bcd6b5ea4339` against the live-resolved base `b645cbfe46d85a0be32ceb8b2639a8040fd0db10` (`resolve-review-base.sh`, exit 0). Spawn-cwd guard: `READY`.

### What I verified (with evidence)

**Scope (C1/C2).** The diff touches only D1–D6, the new predicate (`DashboardWriteAccess`), the seam (`DashboardWriteGuard`), the service mappings and `Main.scala` wiring. There is no dashboard PATCH, auto-layout or form-submit change (D7/D8/D9 remain HEL-1898). There is no migration, schema or frontend change. I grepped every production caller of the guarded repository methods (`replaceContents`, `batchUpdate`, `insertBatchPlaced`, `applyPatch`, `duplicate`, `delete`). Each one is reached only through PanelService or DashboardContentsService after owner/editor admission. FirstRunDashboardService calls `panelService.update` as the dashboard's own owner, so it is unaffected.

**AC1: re-read inside the write's transaction, after its locks, refused writes write nothing.** I traced every path in the diff:
- D1: `PanelPatchOps.applyPatch` (the guard is the first step of one `.transactionally` block).
- D2: `PanelRepository.delete` (the guard runs before `DELETE … RETURNING`, in the same `withSystemContext` transaction).
- D3 and D5: `PanelMutationRepository` (the guard is the `insert` argument of `insertAndAppend`, so it runs after the dashboard `FOR UPDATE`).
- D4: the guard runs after `lockInIdOrder`.
- D6: `DashboardContentsOps` (the guard runs after `lockForDeletion` and the dashboard `FOR UPDATE`, inside `Some`).

The predicate matches the admission rule `AccessCheckerImpl.requireAccess` (owner, then the caller's named grant via `findGrant`). A public grant never admits a write.

The refusal mapping (`DashboardWriteRefusal`) gives a viewer the 403 view-only answer, a public-only caller "Dashboard not found", and everyone else the route's own not-found message. Each mapping is recovered before a catch-all: in PanelBatchWrites it is matched ahead of the "Batch update failed" catch-all, and in `PanelService.update` it sits alongside the IAE→400 case.

**AC2: red-first race tests, each failable by mutation.** `red-run.txt` shows a bug-shaped red, not a compile red. The writes landed: `204 was not equal to 404`, and success bodies came back where a refusal was expected. I ran three mutations myself, one per class, and reverted each with `git checkout -- backend/src/main`. `git status` after each run shows only the pre-existing untracked `evaluation-1.md`.
- **Guard-call removal (D2 delete guard deleted).** `DashboardWriteGrantRaceSpec` went 15 passed / 3 failed. All three D2 tests failed on `raceGuard.fired shouldBe true` (line 38). Transcript: `.concertino/scratch/HEL-1889/skeptic-mut-S1.txt`.
- **M5 (NoAccessPublic mapped like NoAccess).** 14 passed / 4 failed. The public-dashboard race tests for D1, D2, D3 and D4 failed with `"[Panel] not found" was not equal to "[Dashboard] not found"` (line 40). Transcript: `skeptic-mut-S5.txt`.
- **M6 (D6 guard moved ahead of `lockForDeletion`).** 16 passed / 2 failed. Both D6 tests failed with probe outcomes `acquired: SELECT 1 FROM dashboards … FOR UPDATE NOWAIT` and the same for the panel rows, where `55P03` was expected. This shows the NOWAIT probe (C3) really measures lock placement. Transcript: `skeptic-mut-S6.txt`.

**AC3: non-race behaviour unchanged.** `DashboardWriteGuardRoutesSpec` covers each of D1–D6 with five cases: owner, unchanged editor, revoke-first, downgrade-first, and public revoke-first. The happy-path cases assert that the state changed, so they are not vacuous. The evaluator ran these GUARDs on a throwaway checkout of unmodified main: 32/32 green, transcript `.concertino/scratch/HEL-1889/eval-main-guards.txt`, which I read. On main, the D-5 GUARD shows `400 {"message":"content must be a string or null, got 123"}` with nothing stored. I confirmed in code why: `PanelUpdateValidation.validate` dry-applies the config patch (`patchedConfigOf`) before any write. So the D1 single-transaction collapse changes only race behaviour (C2).

**Gates I re-ran (full spec files, lane DB exported, `nice -n 19 sbt -J-Xmx3g`; transcripts in `.concertino/scratch/HEL-1889/`):**
- shard 1, the new specs (`DashboardWriteGrantRaceSpec`, `DashboardWriteGuardRoutesSpec`, `PanelPatchSingleTransactionGuardSpec`, `PatchSetGrantRecheckSpec`): `Tests: succeeded 53, failed 0`, exit 0 (`skeptic-shard1.txt`).
- shard 2, the touched existing specs plus `ExistenceNotLeakedRoutesSpec`, `PanelWriterLockOrderRaceSpec`, `ReplaceContentsLayoutRaceSpec`, `DraftSaveRaceSpec`, the two Mockito specs, `DashboardDeleteRacesPanelDeleteSpec`, `PanelDeleteLayoutStrip*`, `PanelBatchCreateSpec`, `PanelContentOwnershipSpec` and `DashboardContentsReplaceSpec`: 12 suites listed, `succeeded 261, failed 0`, exit 0 (`skeptic-shard2.txt`).
- shard 3, `services.patchsets.*`, `api.routes.patchsets.*` and `api.routes.dashboards.*`: `succeeded 856, failed 0`, exit 0 (`skeptic-shard3.txt`).
- shard 4, `api.routes.panels.*`, `services.panels.*` and `infrastructure.persistence.panels.*`: `succeeded 429, failed 0`, exit 0 (`skeptic-shard4.txt`).

Each shard printed `[hel1468-guard] ScalaTest summary: failed=0 aborted=0`.

**Weakened assertions: none found.**
- `PanelWriterLockOrderRaceSpec` W2 adds `DashboardWriteAccessRevoked(DashboardGone)` to the accepted writer failures. That is the new, correct outcome when the racing dashboard delete commits before `lockInIdOrder`: the guard now finds the dashboard gone before the item loop, which used to throw `NoSuchElementException`. The predicate still rejects every other throwable, 40P01 included, and `result shouldBe ((None, None))` plus `exists("dashboards", d) shouldBe false` are unchanged. The spec still detects a deadlock exactly as before.
- In `PanelServiceBatchUpdateErrorSpec`, the matcher was narrowed from `any` to `mEq(dashId)`, which is stricter.
- In `PanelServiceOutputControlsSpec`, the old `replace(any, any)` stub returned the already-patched panel. The new `applyPatch` stub applies the same codec to the stub's panel, so the result is equivalent. No assertion lines changed in either spec.
- `DraftSaveRaceSpec` changes only call signatures. The `replace` writer became `applyPatch` with the same config, the same lock sites and the same expected rows.

**The archived `forbidden-classification.md` edit is acceptable.** It follows established practice: sections F (HEL-1429) and G (HEL-1707) were appended the same way. `ExistenceNotLeakedRoutesSpec:336` requires the producer map and this document to be updated together. The classification is also correct: the 403 is reached only by a holder of a named viewer grant, and every other case gets the absent-resource 404.

**The race harness cannot pass vacuously.**
- `RaceDashboardGuard.require` defers everything into `DBIO.successful(()).flatMap`, so nothing runs when the DBIO is built.
- The racer fires only when the armed site matches, and every race test asserts `fired`. The S1 mutation turned exactly that assertion red.
- The probe outcome list must be exactly `55P03` per statement, so "acquired" or any other error fails. The S6 mutation showed this.
- The racer runs on `superDb`, not the write pool.
- The no-audit assertion has a positive control: the unraced editor PATCH must produce an audit row.
- The state snapshot covers panel title, appearance, content and `last_updated`, plus the dashboard's `layout`, `layout_version` and `last_updated`.

**The patch-set refusal outcomes are inherited behaviour, not a new defect.** I reproduced them in shard 1's `info` lines:
- update-only: `200 {"edits":[],"failure":"Panel not found"}`.
- delete+update: edit 0 is reported `unrecoverable` and p2 stays deleted.
- undo: `{"status":"failed"}`.

`PatchSetApplyRollback.compensate` recreates a deleted panel through `panelService.create`, which is RLS-backed and refuses the revoked editor. On unmodified main, the same request with the revoke landing just before edit 2's admission produces the identical outcome: the update is refused at admission, then the rollback create is refused. The re-check only moves the refusal point inside the write; it adds no new failure state. The outcome is reported honestly in the body (`unrecoverable`/`failed`, never a 5xx or a silent success), and design Risks records it as inherited, matching HEL-1882.

**UI:** no frontend change, so the UI step was skipped.

**Worktree left clean.** `git status --short` shows only the pre-existing untracked `evaluation-1.md`, and HEAD is unchanged at `a4b19d8bd`. No sbt or JVM process remains.

### Verdict: CONFIRM

### Non-blocking notes
- The race tests assert the refusal through the routes. The `refused` recovers in `PanelLifecycleWrites` also turn the patch-set path into a `Left` rather than a 500 (shown by `PatchSetGrantRecheckSpec`, all `< 500`).
- Changes to the timing of the dashboard-delete race (W2: a delete committing before the lock now answers 404 `Panel '<id>' not found` instead of 400 `Batch update failed`) affect race behaviour only, and the new answer is better. It is worth one line in the PR body.
- No gate defect to record: no report I drilled into relied on mtime ordering.
