## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed at `e7f1e92034e3f3f02476fba81880c36eac430369`, base `20e0bbe360ca8c9fa855b3bf297072a3f6aa7034` (resolved live).
This round covers the diff since `569c1584c`; evaluation-1.md covers the rest and still holds.

### Phase 1: Spec Review — PASS

Issues: none. The new commit changes no SQL statement and no statement order, so the findings and mutation evidence of
evaluation-1.md still apply. Constraint C1 is honoured: the race spec's assertions are unchanged.

### Phase 2: Code Review — PASS

Issues: none.

- Change request 1, resolved: `PipelineDeletion.scala` imports `SqlTextArrays.setTextArray`; the private copy and its two
  imports are gone.
- Change request 2, resolved: `superExec` and `savedRows` are defined once under `backend/src/test`, in `LockRaceSupport`.
- The empty-list test now has a name that matches what it asserts.

| Check I ran | Result |
| --- | --- |
| The 4 new specs, the 5 other specs on `LockRaceSupport`, `ResourceTagMigrationSpec`, `WorkspaceTeardownServiceSpec` | 11 suites, 60 of 60 pass |
| `check:scala-quality`, `format:check`, `openspec validate --strict` | all pass |

Not run in this round: lint and the dev tool selftests (no JavaScript changed since they passed), and the full `sbt testFull`.

**The leftover probe without its source.** The claim in design.md, "Measured but not fixed here" (a) to (c), stands. The probe
output names each case and its count, and the code gives the same answer by itself. The only `DELETE FROM node_snapshots`
statements in the main Scala sources are:

- the replace before a write (`NodeSnapshotRepository.scala:119-123`);
- the removal of a root (`PipelineStepTopologyOps.scala:177-179`, and `PipelineDraftWrites.scala:262-264` in a draft save);
- the new pipeline delete (`PipelineDeletion.scala:31`).

A step delete, an Output delete and a data source delete contain none of them, and the table has no foreign key, so their rows
must stay. For (d), `deleteStepsCoreAction` (`PipelineStepDeleteOps.scala:131`) deletes from `pipeline_steps` only. The probe is
not needed to carry the claim, so its missing source blocks nothing.

### Phase 3: UI Review — N/A

No frontend diff. No server was started.

### Overall: PASS

### Non-blocking Suggestions

- design.md could cite the code locations above beside (a) to (c), so that a reader does not depend on the probe output alone.
