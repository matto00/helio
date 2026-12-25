## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed at `e7f1e92034e3f3f02476fba81880c36eac430369`, base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034` (resolved live).

### What I verified (with evidence)

**AC1, every delete path, same transaction: met.**
- `git grep` over all tracked files outside the specs: the only deletes of `pipelines` are `PipelineDeletion.scala` (used by
  `PipelineWriteOps.delete` and `WorkspaceTeardownRepository`), `userCleanupCore.cjs` and `scripts/dev-data/sql.cjs`. No Scala code
  deletes a user. `evidence/neighbouring-tables.txt` lists the foreign keys around `pipelines`; none cascades into it.
- Both call sites run inside one `withUserContext` transaction. The rows go before the pipeline row, as RLS requires.
- Undo and rollback go through `PipelineService.delete`. They never re-create a pipeline under its old id.

**AC2, a late write cannot bring rows back: met.**
- `node_snapshots` has inserts in one place, `NodeSnapshotRepository`, with two production callers: the run's success chain
  (`runGuardAction`, pipeline row `FOR KEY SHARE` first) and the backfill (`requireLockedAction`, same lock first).
  Both conflict with the delete's `FOR UPDATE`. No code on these paths raises the isolation level.
- The race spec uses the real repositories in both orders, for run, backfill and teardown. It decides on the row count, and
  only then checks that the second side waited.

**AC3, neighbouring tables: met.** The design table agrees with the catalog output. I checked in code the claims a catalog cannot
show: `PipelineRunCache` is written only by `SparkJobSubmitter`, whose `submit` has no caller, and
`StoredObjectDeletionRepository.classify` does scan `node_snapshots.data`. Rows under kept pipelines (a) to (c) rest on the probe
output, and for (d) `deleteStepsCoreAction` deletes only from `pipeline_steps`.

**AC4, tests: met.**
- My own run: 8 suites, 54 of 54 pass, exit 0. It holds the four new specs, `PipelineCascadeLockOrderRaceSpec`,
  `OutputBackfillGrantRecheckSpec`, `ResourceTagMigrationSpec` and `WorkspaceTeardownServiceSpec`.
- The new database specs connect as a NOSUPERUSER, NOBYPASSRLS role; the superuser only seeds and counts.
- `red-main.txt` fails 6 tests on leftover counts (4, (4, 4), 2), not on timeouts. All six mutation files turn named tests red;
  the race mutations show the leftover count (C1). I read these files and did not re-run the mutations, because I may not change code.
- `selftest:dev-data` 114 of 114; `userCleanup.selftest.mjs` 65 of 65; `check:scala-quality` and `openspec validate --strict` pass.

**AC5, proposal only: met, and safe to hand over.**
- The diff has no migration, SQL file or job. The helper uses only ids it has just locked in `pipelines`, and both dev tools select
  through existing `pipelines` rows, so none of them can match a row already left behind.
- I ran the document's SQL in the lane database, in one transaction that I rolled back: 2,500 leftover rows under 250 ids beside
  200,000 live rows, as a NOSUPERUSER, NOBYPASSRLS role that is a member of `helio_privileged`.

  | Step | Result |
  | --- | --- |
  | Count and batch without the bypass role | 0 and 0, the false "good news" the document warns of |
  | The count query as `helio_privileged` | `rolbypassrls` t; 2,500 rows, 250 ids |
  | The step 3 batch, four times | 1000, 1000, 500, 0 rows deleted, 14 to 19 ms each |
  | Live rows afterwards | 200,000, unchanged |
  | A `DELETE` inside the `BEGIN READ ONLY` wrapper | refused by PostgreSQL |

- Choosing the id list once is safe: a pipeline id is not used again after a delete.

**Cost.** `delete-timing.txt` (non-superuser role): at most 2.3 s for 500,000 rows, under the 10 s limit in design D5.

Not done: I did not start the app, so I have no end-to-end check through HTTP. The full `sbt testFull` was not run here either.

### Verdict: CONFIRM

### Non-blocking notes

- `leftover-rows-cleanup.md`, step 3: the batch is shown without `BEGIN; SET LOCAL ROLE helio_privileged; ... COMMIT;`. The text says
  "As `helio_privileged`", but a copy of the bare statement run as `helio` deletes 0 rows with no error. The count in step 4 would
  show it. Printing the wrapper would be kinder to the owner.
- Same document, "Only after the fix is deployed": say "and the old revision has stopped", since an old instance that is still
  draining can leave new rows behind.
- The source of the probe behind `leftover-under-kept-pipelines.txt` is not committed (evaluation-1.md says so too).
