## Skeptic Report: final gate (round 2, skeptic-final-2.md)

Reviewed commit: `a6f8af4deeb54bfc63a98e2883c125ba865a0469`, against `3e0b46921` (live `origin/main`, unchanged at the end).
Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/skeptic-final-2/`. I ran the backend probes in a
disposable detached worktree of the reviewed commit, now removed.

I tried to make this change delete rows that something reads, leave rows behind, or let a run write them back. I could not.
The flaky spec from round 1 is fixed.

### What I verified (with evidence)

**Change request of round 1 (flaky `PartDeleteLateWriteRaceSpec`): met**
- The first side now counts as parked only when it waits for the harness's own advisory lock (class, key, not granted). All three
  park waits use it. `secondWaited` is unchanged. The commit has no product code.
- My loop: both late-write race specs, 34 runs in a row, 30 of 30 passed each time. 14 of those runs were limited to two CPU threads.
  At the old rate of about one in seven, 34 clean runs by luck have a chance of about 0.5%.
  Refs: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final-2/loop-b.txt`, `loop-c.txt` beside it
- The recorded evidence holds: 30 runs with 24 passed each; with the weak lock, 11 of 24 cases fail.

**Criterion 1, the rows go in the same transaction**
- V174's trigger fires on every `DELETE` on `outputs`, cascades included, at commit in the deleting transaction. No code changes the
  node of an existing Output (its updates touch name, config, schema and update time only), so `DELETE` is the only way a node loses one.
- Over REST on the running app: with two Outputs on a step, deleting the first kept the rows, and deleting the last removed them. A new
  Output on that step was filled by its backfill. Then the step delete and the root removal. In the database only the remaining root's
  3 rows were left.
- Lane database after all app runs: 107 saved rows in 12 pipelines, none on a node without an Output.

**Criterion 2, a run cannot bring them back**
- The two production writers are the only callers of a snapshot write, and both use `replaceForOutputs`: pipeline row first
  (`FOR KEY SHARE`), then the Outputs on the node now.
- My own probe, with combinations round 1 did not cover, on an app role that is neither superuser nor BYPASSRLS: 160 random interleaves.
  They were two deletes of a node's two Outputs with two runs; a delete, a run and a new Output on the same node; both deletes, a new Output
  and a run; and another user's source delete with both deletes and a run. Result: 80 emptied nodes with no row left, 40 nodes that
  kept an Output with all their rows, the untouched roots intact, 0 failed operations, 0 deadlocks.
  Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final-2/probe.txt`
- Control: with the "no Output on the node" check switched off, the same probe reports 22 violations.
  Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/.concertino/scratch/HEL-2272/skeptic-final-2/probe-mut.txt`

**Criterion 3, rows still read are kept**
- Every `SELECT` on `node_snapshots` is in the snapshot repository, and its callers start from an Output's node. The probe above and
  `PartDeleteSnapshotRowsSpec` / `PartDeleteDraftSaveRowsSpec` cover a second Output, a promoted child step, another root, another
  pipeline, a rollback, and an Output replaced on the same node.

**Criterion 4, non-superuser role**
- The specs use the app role of `LockRaceSupport`. I read its attributes from `pg_roles` in the probe: super false, bypass false.

**Neighbouring data.** Opt-in full rows (`node_payload_history`) go at the next retention pass, which deletes every payload that no
history point links to. The design says so.

**Gates.** 26 backend suites (snapshots, deletes, locks, deadlocks, teardown, backfill, V174): 193 passed, 0 failed, 2 canceled. Both
are opt-in heap measurements that need their own variables (`SchemaRunPathHeapSpec`, `RunPathHeapSpec`).
38 frontend suites on the touched areas: 275 passed. The rest rests on the evaluator's `testFull`, `npm test` and build at `1336285a8`;
only four backend test files changed since, and I ran the specs that changed or use the changed harness for this ticket.

**Undo and the editor.** I ran the flow in the app in real light and dark. After the Undo the rows endpoint answers 0 items and
`materialized: false`. Without a sample the column shows "No saved data yet. Save & run to populate it.", with no caption or marker. It uses
the existing hint style, and both themes match. This is the owner's ruling.

### Verdict: CONFIRM

### Non-blocking notes

- **Merge order.** V171, V172 and V173 are not on main yet. V174 must reach main after them, as `design.md` says. Re-check right before the merge.
- For the PR text, still open: the split of the 31 red cases (25 left-over rows, 5 foreign key failures, 1 guard), and do not say that a
  user can delete a source that feeds one of several roots, because the REST route refuses it.
- `evaluation-3.md` is staged but not committed, and this report is new. Commit both before delivery.
