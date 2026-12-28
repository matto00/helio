## Skeptic Report: final gate (round 1, skeptic-final-1.md)

Reviewed commit: `ca13a2c2956bfc7c50a8dc0f39d922403865ee1e`, against `3e0b46921` (live `origin/main`, unchanged at the end).
Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/skeptic-final/`.

The product change is right. I found no way to delete rows that something reads, to leave rows behind, or to write them back.
One of the new race specs is flaky: it fails in about one run of seven. That is the only reason for the verdict.

### What I verified (with evidence)

**Criterion 1, the rows go in the same transaction**
- V174: the deferred trigger covers every `DELETE` on `outputs`, cascades included. `CHECK ((node_step_id IS NULL) <> (root_id IS NULL))`
  holds on both tables, so its two branches cover every row.
- I listed every deletion of `outputs`, `pipeline_steps`, `pipeline_roots` and `data_sources` in the persistence code. Each one takes
  `hel2272_lock_pipelines_for_delete`, or deletes the whole pipeline under its own `FOR UPDATE`.
- V174's lock function differs from V137's only in its name, the lock strength and a comment, so its grants work as V137's do.
- Lane database after my app runs: 104 saved rows in 11 pipelines, none on a node without an Output.

**Criterion 2, a run cannot bring them back**
- `overwriteRows` and `overwriteRowsWith` have no production caller. Both writers call `replaceForOutputs`, whose guard takes
  `FOR KEY SHARE` on the pipeline row before it reads the Outputs.
- My own stress probe, on the NOBYPASSRLS app role: 300 real runs and backfills, ungated, each against one of the five deletes at a
  random moment. No row of a node without an Output, no node with an Output left empty, no deadlock, no failed writer.
  Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final/skeptic-final-1-stress.txt`
- The same probe with the weaker lock (`hel1629_lock_pipelines`) reports 11 failures: deadlocks and foreign key errors. So it can fail.
  It showed no left-over row in that mutation, because the trigger and the check in the write still held.
  Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final/skeptic-final-1-stress-mut.txt`

**Criterion 3, rows still read are kept**
- Every reader starts from an Output's node (`evidence/readers.txt`, checked against the calls). No step, preview, alert or other
  pipeline reads `node_snapshots`. Steps keep their id when they are promoted or moved.
- The trigger judges at commit, so replacing an Output on the same node keeps the rows. Specs cover this on a step and on a root.

**Criterion 4, non-superuser role**
- The specs run on `LockRaceSupport`'s app role. `V174DeleteUnreadSnapshotsMigrationSpec` has a positive control: the caller's own
  `DELETE` matches 0 rows.

**Undo and the editor**
- I ran the flow in the app (ports 7704 / 10611, dark). After the Undo the rows endpoint answers 0 items, `materialized: false`.
  With the sample blocked, the column shows only "No saved data yet. Save & run to populate it." It uses the existing hint style.
- My "light" run stayed dark, because the app reads its theme from local storage. For light I looked at the evaluator's image
  (`eval2/light-desktop-nosample-after-undo-restored.png`), which matches.
- 60 jest tests for the touched files pass.

**Gates.** I ran 13 backend suites: 125 of 126 passed. The failure is change request 1. The evaluator's `testFull` covers this code,
because the only later commit adds its report.

### Verdict: REFUTE

### Change Requests

1. **`PartDeleteLateWriteRaceSpec` is flaky.** The case is "a run racing a root removal, should leave no saved rows when the write
   commits first". It fails with `the second side must wait for the first: false was not equal to true` (line 22).
   - **Rate.** 3 of 13 runs on the untouched commit, and 2 of 20 with a print added to the harness. All five were this case. The
     row-count assertion before it passed each time.
     Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final/skeptic-final-1-loop-6.txt`
   - **Cause, seen in the failing runs.** `writeFirst` (`PartDeleteRaceSupport.scala:246`) calls `awaitLockWaitOf("writer", w)`, which
     accepts any lock wait of the writer. A run also updates its `pipeline_runs` row in parallel, and that update briefly waits for the
     `FOR SHARE` the node write's guard holds. In both failing runs I instrumented, the only wait seen was that one:
     `transactionid | update "pipeline_runs" set "status" ...`, not `advisory`. The harness then starts the delete before the write is
     parked, and the delete can finish between two node writes without waiting.
     Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final/skeptic-final-1-probe-11.txt`
   - **Why it blocks.** It will turn CI red on unrelated PRs. It also breaks constraint C1: a missing interleave decides the test.
   - **Fix, in the harness only.** Wait for the park itself: a writer session that waits on this harness's own advisory lock
     (`pg_locks` with `locktype = 'advisory'`, `classid = 2272`, `objid = 1`, `NOT granted`, or `wait_event = 'advisory'`). Do the same for
     the parked deleter in `deleteFirst` (line 265). Do not drop or weaken the `secondWaited` assertion.
   - **Proof.** Run the whole spec at least 30 times in a row with no failure, and record it. At the rate above, 30 clean runs by
     luck have a chance under 1%. Show that a mutation (the weak lock at the delete sites) still turns it red.

### Non-blocking notes

- `specs/pipeline-draft-save/spec.md` says the editor SHALL "never show an empty result as if the run had returned none". The accepted
  window (an Undo while a run is going) breaks that sentence. The design and the docs name the window; the spec should too.
- Still open from the evaluator, for the PR text: give the split of the 31 red cases (25 left-over rows, 5 foreign key failures, 1
  guard), and do not say that a user can delete a source that feeds one of several roots.
- Add U+FFFF to `Awkward` in `NodeSnapshotBatchStatementSpec`, as the evaluator suggested. This is the moment, since the test code is open.
