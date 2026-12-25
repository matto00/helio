## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at `569c1584cdd1788a33dc09b57312590c8f7b4bdb`, base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034` (resolved live).

The behaviour is correct and well proven. The FAIL is for duplicated helpers only.

### Phase 1: Spec Review — PASS

Issues: none.

- AC1: both application delete sites use `PipelineDeletion.deleteOwnedAction` in the caller's transaction. The other raw deletes of
  `pipelines` are the two dev tools, which are fixed too, and test fixtures.
- AC2: `FOR UPDATE` in the delete conflicts with the `FOR KEY SHARE` of `runGuardAction` and of the new `requireLockedAction`.
  These guard the only two production callers that insert `node_snapshots` rows.
- AC3: the design table matches `evidence/neighbouring-tables.txt`.
- AC4: red-first evidence shows leftover counts (4, (4, 4), 2), not timeouts. This honours constraint C1.
- AC5: `leftover-rows-cleanup.md` is a document only. No migration, script or job ships.
- Rows already left behind: nothing here can delete them. The helper uses only ids it has just locked in `pipelines`.
  `userCleanupCore.cjs` and `sql.cjs` select through existing `pipelines` rows of the exact target. A leftover row has no
  `pipelines` row, so no statement matches it.

### Phase 2: Code Review — FAIL

Issues: DRY, see the two change requests.

Checks I ran myself:

| Check | Result |
| --- | --- |
| 4 new specs and `ResourceTagMigrationSpec` | 30 of 30 pass |
| 141 further spec classes that touch patch sets, teardown, backfill, outputs and pipeline routes, and that the executor's list did not include, in 2 shards | 692 and 648 pass, 0 fail |
| `selftest:dev-data`; `userCleanup.selftest.mjs` | 114 of 114 pass; pass |
| `lint`, `format:check`, `check:scala-quality`, `openspec validate --strict` | all exit 0 |
| Own mutation: `requireLockedAction` checks access first and locks second | red as it should be: "saved rows left behind a deleted pipeline: 2 was not equal to 0" in the backfill, delete-first case; the other 5 race tests stay green. File restored |

Not run: the full `sbt testFull`, and the executor's 141 listed spec classes (I read their logs only). `run-shard-03.txt` holds
one failure, `ResourceTagMigrationSpec`; the later stand-in table fixes it, and it passes in my run.

Committed evidence compared with its claims: the red, green, mutation and timing files are byte-identical to the runner's
output in the lane scratch folder, and the times quoted in design.md and `leftover-rows-cleanup.md` match them.

### Phase 3: UI Review — N/A

No frontend diff, and the orchestrator ruled out a UI phase. `openspec/specs/**` is not changed on this branch (deltas only). No server was started.

### Overall: FAIL

### Change Requests

1. **Reuse the shared `text[]` binder.** `PipelineDeletion.scala:26-28` defines a private `setTextArray` that is identical to
   `com.helio.infrastructure.persistence.SqlTextArrays.setTextArray`, which five files in the same package already import
   (for example `PipelineDefinitionLocks.scala:3`). Delete the private copy, import the shared one, and remove the
   `SetParameter` and `java.sql.Types` imports that are then unused. The older private copies in other files are out of scope.
2. **Share the new specs' helpers.** This change adds `superExec` and `savedRows` three times:
   `PipelineDeleteSnapshotRowsSpec.scala:44,62`, `PipelineDeletionHelperSpec.scala:37,42` and
   `PipelineDeleteLateWriteRaceSpec.scala:98,103`. All three specs already mix in `LockRaceSupport` (168 lines), which holds the
   sibling helper `exists`. Put one `protected` copy of each there and delete the three private pairs. Check that the other
   users of `LockRaceSupport` still compile.

After the fix, re-run the four new specs and the specs that extend `LockRaceSupport`. The mutations need no re-run: neither
request changes a statement or its order.

### Non-blocking Suggestions

- `PipelineDeletionHelperSpec`, "run no statement for an empty list": it only asserts that the result is 0, which would also hold if
  statements ran. Rename it to "delete nothing for an empty list".
- `evidence/leftover-under-kept-pipelines.txt` is the output of `Hel2265LeftoverProbeSpec`, whose source is not committed, so a
  reader cannot see what (a) to (c) did. Add the probe source as a `.txt`, as was done for `delete-timing-commands.txt`.
