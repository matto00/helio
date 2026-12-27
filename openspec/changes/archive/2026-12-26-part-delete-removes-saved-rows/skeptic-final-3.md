## Skeptic Report: final gate (round 3, skeptic-final-3.md)

Reviewed commit: `705a89ead0963d769479f91c159d2933b70f0ba7`, against `3e0b46921` (live `origin/main`, unchanged at the end).
Raw output of my runs: `/home/matt/Development/helio/.concertino/scratch/HEL-2272/skeptic-final-3/`. Durable copies: the same path under
`/home/matt/Development/helio/.concertino/runs/HEL-2272/evidence/`.

I found no way for this head to delete rows that something reads, to leave rows behind, or to let a run write them back.

### What I verified (with evidence)

**What changed since the last confirmed commit (`a6f8af4de`)**
- `git diff a6f8af4de HEAD -- backend frontend docs` lists two files: `NodeSnapshotOverwriteOps.scala` (one branch and its comment) and
  one new case in `PartDeleteSnapshotRowsSpec.scala`. The squash and the archive changed no code.

**The fix**
- Before it, `replaceForOutputs` with neither a step nor a root id found every root-bound Output, and the replace then deleted every root's
  rows. That is the worst error this ticket can have. Now such a call finds no Output, writes nothing and does not run `andThen`.
- It cannot stop a real write. The run chain takes its ids from a `StepKey` or a `RootKey`. The backfill takes them from the Output's own
  node, and V98's check on `outputs` requires exactly one of the two.
- The new case asserts the rows of both roots, the returned ids and `andThen`. The recorded red run shows (1, 0) in place of (2, 2).
- `check-node-root-encoding`: clean, exit 0, and its self-test passes. It is the check that failed in CI.

**Criteria 1 and 3: rows go with the last Output, rows still read stay**
- I read V174, every lock site and both writers again. The trigger covers every `DELETE` on `outputs` and judges at commit. No code moves an
  existing Output to another node. Both SQL branches match V98's constraint on both tables.
- Over REST on the running app: deleting one of two Outputs on a step kept its rows and deleting the last removed them. A new Output there was
  filled again. After the step delete and the root removal only the remaining root's rows were left. `api.txt`

**Criterion 2: a run cannot bring them back**
- `NodeSnapshotWriterGuardSpec` and my own search agree: production writes rows only through `replaceForOutputs`.
- The race specs with real runs and backfills, in both orders, pass on this head (see Gates).
- My own probe over HTTP: 48 pipelines, a run started 0 to 60 ms before an Output, step or root delete. No 5xx, and every remaining
  Output kept all its rows. `race.txt`. Limit: I did not measure how many of these pairs overlapped. The proof of the interleaves is in the race specs.
- The first version of this probe reported empty Outputs. The cause was the run rate limit (429) of the one test user; with one user per six
  pipelines there was no violation.
- Lane database afterwards: 52,414 saved rows in 69 pipelines, 0 on a node without an Output. Control: the same query finds an inserted
  stray row (rolled back). `db.txt`

**Criterion 4: non-superuser role.** The specs use the app role of `LockRaceSupport`, which is neither superuser nor BYPASSRLS.

**Undo and the editor.** I ran the flow in the app in light and dark and looked at the images. After the Undo the rows endpoint answers 0 items
and `materialized: false`. Without a sample the column shows only "No saved data yet. Save & run to populate it.", in the existing hint
style, the same in both themes. This is the owner's ruling. One dark run of four timed out: the script looks for the confirm dialog once,
after 800 ms, and missed it. The other three passed.

**Gates.** 19 backend suites on this head (part deletes, V174, snapshots, late-write races, deadlocks, backfill, run chain, teardown): 175
passed, 0 failed. `suites.txt`. For the rest I rely on the full run at `1336285a8` and the evaluator's 185 suites on this head.

### Verdict: CONFIRM

### Non-blocking notes (before the merge)

- **This head has no CI run yet.** PR #1600 is still at `2ab2cd6b2`, where the `frontend` job failed. Push, then wait for green on the new head.
- **The PR text will be wrong after the push.** It says only four backend test files and files under `openspec/` changed after the full
  backend run. `NodeSnapshotOverwriteOps.scala` changed too.
- **Merge order.** `origin/main` ends at V170. V171, V172 and V173 must land before V174.
- `evaluation-4.md` and this report are not committed yet.
