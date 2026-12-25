## 1. Red first

- [x] 1.1 `PipelineDeleteSnapshotRowsSpec` (non-superuser app role, `LockRaceSupport` pools): delete and teardown leave no step-bound or root-bound rows; other pipelines' rows stay; dry run, blocked teardown and a grantee's delete keep them. Also call the helper directly: as a viewer grantee on the app role, and with a non-owner id on a connection that bypasses RLS; both delete nothing
- [x] 1.2 `PipelineDeleteLateWriteRaceSpec`: real run write (`runGuardAction`) and real backfill guard against the real delete, in both orders, never sleeps; the teardown site in at least one order. The driver goes on when the second side is seen waiting on a lock OR has completed, so a missing lock cannot fail the test as "the interleave did not form". The deciding assertion is the `node_snapshots` count after both sides finish; that the second side waited is a separate, later assertion
- [x] 1.3 Run both on unchanged main code, save the raw output as `.txt` in `evidence/`, and commit it. It must show leftover row counts, not timeouts or setup errors

## 2. Backend fix

- [x] 2.1 `PipelineDeletion.deleteOwnedAction` (design D1), used by `PipelineWriteOps.delete` and `WorkspaceTeardownRepository`; correct the comments at both sites
- [x] 2.2 `PipelineWriteAccess.requireLockedAction` (D3), used by `PipelineRunBackfill`; correct the stale guard comment in `NodeSnapshotOverwriteOps`
- [x] 2.3 Guard spec: main sources delete from `pipelines` only in the helper, matching what design.md "Risks" lists
- [x] 2.4 Mutations, each run and recorded: no `FOR UPDATE`; rows deleted after the pipeline; no `FOR KEY SHARE` in the backfill; steps 2 and 3 use the input ids instead of the locked ids (grantee test); no owner filter (bypass-RLS test). Race mutations must show the leftover count. The guard scanner must hit both forms on main today (`owned.delete`, `pipelinesTable.filter(...).delete`) and a raw SQL delete. Each must turn a named test red
- [x] 2.5 Existing lock and teardown specs stay green (`PipelineCascadeLockOrderRaceSpec`, `OutputDeleteRacesPanelCreateSpec`, `OutputBackfillGrantRecheckSpec`, teardown specs, definition-lock specs)

## 3. Dev tools

- [x] 3.1 `userCleanupCore.cjs` and its selftest, red first
- [x] 3.2 `scripts/dev-data/sql.cjs` and `selftest:dev-data`, red first, for the pipeline and user kinds
- [x] 3.3 `docs/dev-data-teardown.md`: kinds table and "What is left behind"

## 4. Measurements and reports

- [x] 4.1 Time the delete under the non-superuser role at 100,000 and 500,000 rows, and a teardown of several pipelines (D5); record commands and raw output in `evidence/`
- [x] 4.2 Confirm the neighbouring-tables table in design.md with code or probe evidence; fill in the open rows
- [x] 4.3 Confirm "Measured but not fixed here" (a) to (d) with evidence
- [x] 4.4 `leftover-rows-cleanup.md`: read-only count query (rows, size, distinct pipeline ids), the RLS warning, and the proposal with time and locks measured on about 3 million synthetic rows in the lane database. Ship no SQL file, script, job or migration that deletes them

## 5. Verification

- [x] 5.1 Backend specs for every touched area, lint, format, selftests; `openspec validate`

## Standing Constraints

- [C1] Every race test decides on the node_snapshots count after both sides finish; red and mutation evidence shows that count, never a timeout or a missing interleave.
