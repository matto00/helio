## Evaluation Report — EVAL_CYCLES=0 (evaluation-3.md)

Reviewed: `140438f78bbc5b9ab9c969f0379899382a6d9632`, only the difference from `c79d736a0` (passed in `evaluation-2.md`).
I ran no full suite.

### Phase 1: Spec Review — PASS

- The commit touches 8 files: one comment in `PreparedCluster.scala`, one browser test, and change-folder documents. No product code.
- It carries out the three suggestions of `evaluation-2.md`. `changed-files.md` no longer names the files main deleted. `timing.md` and
  `faults.md` now give the cause, and it agrees with the code and the probe.

### Phase 2: Code Review — PASS

**The backend change is a comment only.** The diff replaces one `//` line with two. The compiled behaviour is the same, so the 12-shard run
on the combined code (code key `9d53e565`, all 12 exit 0, every log matches its recorded hash) still speaks for this code. The code key itself
has changed (`3620046b`), so the reuse script will say RUN; this report is the reason not to. `PreparedClusterSpec` was run on the new key: 7 of 7.

**The fixed test still tests the product.**
- Only the network reply is replaced. The answered row goes through `getOutputRows`, `useSavedOutputRows`, `isNeverSaved` and the table
  renderer before the test can see it. The page asked for it once (`?offset=0&limit=500`). The label and caption come from
  `liveOutputSource`, which the reply does not influence.
- The reply has the same six fields as the server's real one (recorded in the red proof), with `materialized: true`.
- The saved row is checked first, so label and caption are judged after the reply, not while it loads. The timing fault is gone.
- **No assertion was lost.** The three earlier ones are unchanged and one is added. The request budget in `afterEach` still applies.
- The case of a pipeline that never ran ("No saved data yet") keeps its own jest test.

**The red proof is genuine.** The three raw logs are contained line for line in `red-hel1632-stale-label.txt`. The planted fault is in product
code, the failure is at the "stale" assertion after the saved row was found, and the old test's failure and its pass with a 4 s delay confirm the cause.

**Commit hook** (`commit-fix3.txt`): jest 1432 + 14223 passed, commit made with hooks on.

### Phase 3: UI Review — PASS (test only)

My small check, on this lane's servers and database
(`/home/matt/Development/helio/.concertino/scratch/HEL-2301/eval3-hel1632.txt`, probe source `eval3-probe.spec.ts.txt` beside it):

| Run | Result |
| --- | --- |
| Committed test, unchanged code | passed |
| Same steps through my probe, unchanged code | passed: "stale", the saved row and the caption are on screen |
| Same steps, different fault: an AI step's data is labelled "saved" instead of "stale" while a draft exists | failed at `Output is stale` |

This is the fault the title names, and a different one from the executor's. I planted it in the module sent to the browser, so no file of the
product was edited. The probe is out of the worktree, the servers are stopped and the test users are deleted.

My first server start failed because I had not set `DB_USER`; the second, with it set, was healthy.

### Overall: PASS

### Non-blocking Suggestions

- none
