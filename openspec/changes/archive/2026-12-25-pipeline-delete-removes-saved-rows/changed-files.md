## Backend

- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineDeletion.scala` — new: the one pipeline delete (lock rows, delete saved rows, delete pipelines).
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineWriteOps.scala` — `delete` uses the helper.
- `backend/src/main/scala/com/helio/infrastructure/persistence/workspace/WorkspaceTeardownRepository.scala` — the teardown uses the helper.
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineWriteAccess.scala` — `requireLockedAction`: `FOR KEY SHARE`, then the access check.
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunBackfill.scala` — the backfill write uses it.
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotOverwriteOps.scala` — corrected the guard comment.

## Backend specs

- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/PipelineDeleteSnapshotRowsSpec.scala` — delete and teardown, under the non-superuser role.
- `backend/src/test/scala/com/helio/services/pipelines/PipelineDeleteLateWriteRaceSpec.scala` — late run and backfill writes, both orders.
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/PipelineDeletionHelperSpec.scala` — the helper refuses non-owners.
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/PipelineDeleteSitesGuardSpec.scala` — no other delete of `pipelines` in main sources.
- `backend/src/test/scala/com/helio/infrastructure/persistence/ResourceTagMigrationSpec.scala` — pinned to V93, so it needs a stand-in `node_snapshots` table (as it already stubs other later objects).

- `backend/src/test/scala/com/helio/infrastructure/persistence/panels/LockRaceSupport.scala` — shared `superExec` and `savedRows` for the three new specs that had their own.

- `backend/src/test/scala/com/helio/services/pipelines/LateFinisherDeleteAfterWonSpec.scala` — a delete between two node writes now leaves no saved rows; the run's answer and event assertions are unchanged.
- `openspec/specs/pipeline-run-reaper/spec.md` (and this change's delta) — the two deletion scenarios say the same.

## Dev tools and docs

- `e2e/support/userCleanupCore.cjs`, `e2e/support/userCleanup-selftest/sql.mjs` — lock the users' pipelines, delete their saved rows.
- `scripts/dev-data/sql.cjs` — delete the saved rows of every reached pipeline.
- `scripts/dev-data.selftest.mjs`, `scripts/dev-data/selftest/cases-saved-rows.mjs` — cases for it.
- `docs/dev-data-teardown.md` — saved rows go with the pipeline; the REPEATABLE READ limit.

## Change documents

- `openspec/changes/pipeline-delete-removes-saved-rows/design.md` — measurements, neighbouring tables, the design gate's four notes.
- `openspec/changes/pipeline-delete-removes-saved-rows/leftover-rows-cleanup.md` — count query and cleanup proposal; nothing runs it.
- `openspec/changes/pipeline-delete-removes-saved-rows/tasks.md`, `evidence/` — progress and raw output.
