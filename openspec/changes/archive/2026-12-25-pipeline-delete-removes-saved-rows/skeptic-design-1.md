## Skeptic Report — design gate (round 1, skeptic-design-1.md)

The fix itself (D1 to D4) is sound: I found no lock-order, RLS or missed-path defect in it. The refutation is about the test
plan: one required mutation cannot go red, and two checks can go red, or stay green, for the wrong reason.

### What I verified (with evidence)

- **Delete paths.** `git grep` over `backend/src/main` finds two deletes of `pipelines` rows: `PipelineWriteOps.scala` `delete`
  (`owned.delete`) and `WorkspaceTeardownRepository.scala` `planAndExecute` (`deletePipelines`). Every service caller goes
  through `PipelineService.delete`. Design.md omits two callers: `PatchSetApplyForward.scala:90` and `ProposalCreateOps.scala:132`.
  Both are covered, because they call the same service method. SQL deletes in tooling: `userCleanupCore.cjs` and
  `scripts/dev-data/sql.cjs` only. No foreign key cascades into `pipelines`.
- **Snapshot writers.** The only inserts are in `NodeSnapshotRepository.overwriteRowsActionRendering`. It has three production call
  sites: `RunSucceededWritesChain.scala:99` and `:126` (run guard) and `PipelineRunBackfill.scala:176` (plain read, no lock).
- **Locks.** `runGuardAction` takes the pipeline row `FOR KEY SHARE`, then the run row. V137 takes `FOR NO KEY UPDATE`, which does
  not conflict with it. `FOR UPDATE` conflicts with both. Draft save, step/root removal and Output delete touch dependent rows
  only after lock (3), so step 1 adds no new lock-order edge. `DbContext` sets no isolation level.
- **RLS.** V39/V94 confirm the snapshot policies admit any grantee and turn false once the pipeline row is gone.
- **Probe** on a throwaway private cluster (PostgreSQL 18.7, no TCP, since removed), with the V39/V94 policies and function and a
  NOSUPERUSER, NOBYPASSRLS role under FORCE RLS. Script and raw output:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2265/skeptic-design-probe/probe.sql` and `probe.txt`.
  - Viewer grantee: plain `SELECT` of the pipeline 1 row; `SELECT ... FOR UPDATE` with NO owner filter **0 rows**;
    `DELETE FROM node_snapshots` by raw pipeline id **100,000 rows**.
  - Owner: 100,000 rows in 0.33 s, 500,000 rows in 1.78 s. One run each, small rows, simplified schema (fewer indexes): an
    indication that D5's 10 s limit is not at risk, not a replacement for task 4.1.
  - Snapshot delete after the pipeline delete: 0 rows, no error, as design.md says.
- **Limits.** `RowBudget.RunMaxNodeRows` = 100000, `RunLimits.MaxPostWalkCells` = 3900000, request timeout = Pekko's 20 s default.
- **Scope.** No migration is planned, and nothing planned deletes rows already left behind. All five criteria have tasks.

### Stated selection criterion

none stated (D1 lists refused alternatives with a reason each, but names no single criterion)

### Verdict: REFUTE

### Change Requests

1. **The "no owner filter" mutation (task 2.4) cannot turn a grantee test red as planned (task 1.1, design D1).**
   - `FOR UPDATE` also applies the owner-only `pipelines_update` policy (V39:87; V137's own header says the same). Under the app
     role a grantee locks 0 rows with or without the filter (probe above).
   - `PipelineWriteOps.delete` also checks ownership before it reaches the helper, so a test through that method never gets there.
   - Revise the design fact "RLS does not limit a snapshot delete to the owner; the helper must", to say that step 1's lock is
     already owner-only under RLS and the explicit filter is a second layer.
   - Plan the proof so it can fail. (a) Call the helper directly as a grantee under the app role, with the mutation "steps 2 and 3
     use the input ids instead of the locked ids": the probe shows that one deletes the rows. (b) For the filter itself, call the
     helper directly on a connection that bypasses RLS with a non-owner id, or drop that mutation and record it as equivalent.
2. **The backfill race can go red for the wrong reason (tasks 1.2, 1.3, 2.4).**
   - On main, and under the "no `FOR KEY SHARE`" mutation, the backfill takes no pipeline lock, so the expected lock wait never
     happens. `LockRaceSupport.awaitLockWaitOf` then throws "never waited on a lock: the interleave did not form" after 20 s. That
     is red, but it shows no leftover row.
   - State in tasks.md that the driver goes on when the second side either waits or completes, and that each race test's deciding
     assertion is the `node_snapshots` count after both sides finish. The committed red and mutation output must show that count.
     The lock wait may be a separate assertion after it.
3. **The guard spec (task 2.3) is not shown to fail.**
   - One of the two existing sites is `owned.delete` on a `val`, so a text search for `pipelinesTable...delete` or
     `DELETE FROM pipelines` misses it and the guard would pass without guarding.
   - State what the guard matches, and add to task 2.4 that it goes red on both forms that exist today (`owned.delete` in
     `PipelineWriteOps`, `pipelinesTable.filter(...).delete` in the teardown) and on a raw SQL `DELETE FROM pipelines`.

### Non-blocking notes

- The dev tools can still miss a concurrent run's rows. `sql.cjs` runs at REPEATABLE READ, so a write that commits while it waits
  for the pipeline lock is outside its snapshot. `userCleanupCore.cjs` takes no pipeline lock before the planned snapshot delete.
  Lock the pipelines first in the latter, and state the limit for the former in the docs.
- The backfill also calls `resolveAllRootDataSourcesInternal` and evaluates before it writes; D3 rightly guards only the write.
- D5 covers one pipeline. A tag teardown can remove many at once: add one multi-pipeline timing to task 4.1.
- Add the two omitted callers to design.md, and `pipeline_run_assertions` (cascades through `pipeline_runs`, V84) to the
  neighbouring-tables table. Say in one line whether the in-memory `PipelineRunCache` keeps rows after a delete.
- `NodeSnapshotOverwriteOps.scala`'s comment says the backfill passes no guard; it is already stale. Correct it with task 2.2.
