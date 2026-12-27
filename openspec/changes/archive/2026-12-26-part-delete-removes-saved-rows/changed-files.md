Base: origin/main at 92dcc42bf (merge base).

Backend, main
- `backend/src/main/resources/db/migration/V174__delete_unread_node_snapshots.sql` — deferred trigger on `outputs` (D1) and `hel2272_lock_pipelines_for_delete` (D2)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineDefinitionLocks.scala` — `FOR UPDATE` lock for writers that delete; comments on the two strengths
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputWriteOps.scala` — both Output delete methods take it
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineStepDeleteOps.scala` — step delete takes it
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineStepTopologyOps.scala` — root removal takes it
- `backend/src/main/scala/com/helio/infrastructure/persistence/workspace/WorkspaceTeardownRepository.scala` — comment only (teardown gets it through `lockPipelinesRootedOn`, as does source delete)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineDraftWrites.scala` — the save picks the lock strength from `removes`
- `backend/src/main/scala/com/helio/services/pipelines/draft/DraftSaveTransaction.scala` — passes the pre-lock plan's choice; 409 when only the locked plan removes something
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotOverwriteOps.scala` — `replaceForOutputs`, the one checked write path (D3)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotRepository.scala` — one insert statement per batch (D4)
- `backend/src/main/scala/com/helio/services/pipelines/RunSucceededWritesChain.scala` — run writes through it; history, payload opt-in and schema only for Outputs still there
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunBackfill.scala` — backfill writes through it
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` — comment only

Frontend
- `frontend/src/features/pipelines/hooks/useSavedOutputRows.ts` — keeps `materialized: false` as `neverSaved`
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputBody.tsx` — "No saved data yet" instead of an empty result
- `frontend/src/features/pipelines/hooks/usePipelineDraftUndo.ts` — Undo clears cached saved rows
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.tsx` — no caption, note or marker over "No saved data yet"
- `frontend/src/features/panels/history/outputHistoryCache.ts`, `frontend/src/features/panels/history/useOutputHistory.ts` — `forgetHistories()`: drop every cached history and have mounted consumers read again (the Undo calls it)
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` — the new counter, which holds no user data
- `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.test.tsx`, `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.draftUndo.test.tsx`, `frontend/src/features/pipelines/hooks/usePipelineDraftUndo.savedRows.test.tsx` — the D5 tests

New specs
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/PartDeleteSnapshotRowsSpec.scala` — each delete, and what is kept
- `backend/src/test/scala/com/helio/api/routes/pipelines/PartDeleteDraftSaveRowsSpec.scala` — draft save, replaced Output, Undo, next run
- `backend/src/test/scala/com/helio/services/pipelines/PartDeleteLateWriteRaceSpec.scala`, `backend/src/test/scala/com/helio/testsupport/PartDeleteRaceSupport.scala` — real run and backfill against each delete, both orders
- `backend/src/test/scala/com/helio/infrastructure/persistence/V174DeleteUnreadSnapshotsMigrationSpec.scala` — as a non-BYPASSRLS role
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotBatchStatementSpec.scala` — statement count and stored values
- `backend/src/test/scala/com/helio/services/pipelines/NodeSnapshotWriterGuardSpec.scala` — production uses only the checked write

Existing specs changed, and why
- `backend/src/test/scala/com/helio/api/routes/pipelines/DraftSaveDeadlockSpec.scala` — adds the `binary_refs` write case (task 1.2)
- `backend/src/test/scala/com/helio/services/pipelines/RunPathHeapSpec.scala`, `backend/src/test/scala/com/helio/services/pipelines/OutputBackfillGrantRecheckSpec.scala`, `backend/src/test/scala/com/helio/services/insights/InsightRenderGuardsSpec.scala`, `backend/src/test/scala/com/helio/services/pipelines/LateFinisherSpecBase.scala`, `backend/src/test/scala/com/helio/services/pipelines/LateFinisherSeamIsolationSpec.scala` — their hook overrode `overwriteRows`/`overwriteRowsWith`, which production no longer calls; moved to `replaceForOutputs`. `RunPathHeapSpec` still passed beforehand while sampling nothing (opt-in measurement re-run after the move: passes)
- `backend/src/test/scala/com/helio/testsupport/RaceLocks.scala` — also fires before `lockPipelinesForDelete`
- `backend/src/test/scala/com/helio/infrastructure/persistence/panels/LockRaceSupport.scala` — `awaitLockWaitOf` can require the wait to be for a harness's own parking advisory lock; `PartDeleteRaceSupport` and `PipelineDeleteLateWriteRaceSpec` pass it, because both could take a passing lock wait for the park (final gate, round 1)
- `backend/src/test/scala/com/helio/services/pipelines/PipelineDeleteLateWriteRaceSpec.scala` — its backfill node had no Output; production backfills only for an Output just created or edited, so the fixture now seeds one. Its run cases still wrote through `overwriteRowsWith`; they now call `replaceForOutputs` with the run guard and seed an Output (review; `openspec/changes/archive/2026-12-26-part-delete-removes-saved-rows/evidence/mutation-race-spec-no-guard.txt`: 5 of 6 red without the guard)
- `backend/src/test/scala/com/helio/api/routes/pipelines/DraftSaveRootsRaceSpec.scala` — the `root.add` control against a root-removing save now also removes the save's pipeline lock (`FOR UPDATE` alone holds the root insert off); a new case against a save that removes nothing keeps the proof for `root.add` alone

Docs and evidence
- `docs/live-draft-preview.md` — 8.3.1 lock (3), 8.5 Undo and saved rows
- `openspec/changes/archive/2026-12-26-part-delete-removes-saved-rows/evidence/` — red runs, mutations, timing, readers, app check

Added after CI's `check:node-root-encoding` failed on PR #1600
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotOverwriteOps.scala` — `replaceForOutputs` with neither a step nor a root id names no Output and writes nothing (it replaced every root's rows)
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/PartDeleteSnapshotRowsSpec.scala` — the case for it; red run in `openspec/changes/archive/2026-12-26-part-delete-removes-saved-rows/evidence/red-write-neither-id.txt`

What the backend red run on main shows (`openspec/changes/archive/2026-12-26-part-delete-removes-saved-rows/evidence/red-backend.txt`, 31 of 56 cases failed)
- 25 are rows left behind.
- 5 (a run, delete first) are not: the rows were already gone, and the run failed on the history foreign key. That is another
  real defect. The row-count red for these cases is `openspec/changes/archive/2026-12-26-part-delete-removes-saved-rows/evidence/mutation-no-output-check-in-write.txt`.
- 1 (the `binary_refs` case) is a guard, not a defect on main: it fails there only because the new wait did not exist.
