## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD c735dff76d6463209f274bb427ae9fd543f65db2 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Most of the prune cost is in the script itself. CONFIRMED.** I fetched the job logs (`gh api --allow-escape-sequences .../actions/jobs/<id>/logs`, saved under
  `.concertino/scratch/HEL-1926/skeptic-logs/`):
  - PR shard 0, job 142864897913: the step ran from 18:11:41 to 18:14:40. The script printed `seconds=179`. The trailing `du -sh` lines all land by 18:14:41.4, so they take under a second.
  - PR shard 1, job 142864899141: `seconds=108`, and the step time matches.
  - main-save shard 0, job 142914671964 (run 46723410026): `seconds=168` against a 168 s step.

  The input is the same on every leg: cas total=1599, ac total=19488, cas about 505 MB before pruning and ac about 80 MB. Yet the time varies from 108 to 179 s, which points to CPU/fork cost rather than data size.
- **Which phase dominates (a sanity check, not a substitute for D1's measurement).** I timed these locally, read-only:
  - `grep -roH` over the local `~/.cache/sbt/v2/ac`, which holds 48k files (2.5x CI's count): 0.5 s.
  - `du -sk` over ac and cas: 0.14 s.
  - The script's per-link loop (`readlink -f` + `dirname` + `basename`, three forks per link), run 3000 times: 5.2 s, about 1.7 ms per link.

  So the grep, comm and du phases cannot account for 100-180 s, and the per-link fork loop is the only plausible candidate. That fits D1's first candidate. D1's "escalate if no phase dominates" fallback is a sound guard.
- **The diagnosis matches the workflow.** I read `.github/workflows/ci.yml:211-376`:
  - The PR canary prune runs on every leg (line 302).
  - The selftest runs on shard 0 only (309-311).
  - The main-only prune and both saves run on shard 0 only (336-359).
  - The job bound is 15 min (217), the step bound is 13 min (321), and the deadline is 660 (332).
- **The orchestrator's timing tables, re-derived from `gh api`.** The ranges are correct, but the data double-counts. GitHub's attempts API returns carried-over job records for jobs that an attempt did not rerun. In run 46668978642, the attempt-2 `backend (0)` (id 142734752545, `run_attempt=2`) has byte-identical `started_at`/`completed_at` (14:34:42Z to 14:49:48Z) to attempt 1's job 142718652432. Only attempt 3 actually re-ran it (17:40:23Z). `timings.py` prints every attempt, so carried-over rows appear as separate measurements. The same applies to main 46690169298 a2, 46708494300 a2 shards 1-3, and most PR a2/a3 rows.
- **The headroom arithmetic, recomputed from the measured numbers under D3's own formula.** The formula is worst pre + 653 s test + post, with a 750 s target.
  - Shard 3 carrying the selftest on main: worst pre 48 (46721423629) + 47 + 653 + 18 = about 766 s.
  - Shard 0 on main-save after D2, with a fast prune: about 43 + 653 + (about 10 prune + about 19 save + 9) = about 734 s.

  D1+D2 reduce the worst leg from about 783 to about 766 s, but by the design's own formula that still exceeds 750. D3's timeout raise is therefore close to certain, not contingent.
- **Guarantees.**
  - D2 keeps the selftest running once per CI run, inside a gating matrix leg. Any leg failing fails `backend`, and `ci-complete` needs `backend`.
  - D1 keeps the main-save prune and the every-leg canary, so no guarantee is weakened.
  - D3's safety argument holds: the 660 s deadline and the 13 min step bound still stop a hang.
  - The existing spec "Every CI job owned here has a bounded run time" (2-3x typical) is not violated by a modest raise.
  - The ADDED requirement does not contradict `ci-actions-cache-budget` "The backend compile cache does not accumulate history".
- **References D2 must update.** Found by grep: `ci.yml:307-310` (comment, step name, `if`) and `scripts/ci-sbt.selftest.mjs:3` ("shard 0"). No check script asserts the selftest's shard. The other "shard 0" mentions concern saves and stay as they are.
- **D4 tooling exists:** `backend/project/gen-test-suite-weights.py`, `TestShards.scala` and `test-suite-weights.tsv` are all present.

### Verdict: REFUTE

The design is sound in substance and the diagnosis holds up against ground truth. Two defects would make the executor produce wrong red evidence or a proof it cannot run. Both are cheap to fix in the artifacts.

### Change Requests

1. **The before-evidence double-counts carried-over job records (D5, task 1.1, proposal "Why").** An attempt's jobs API returns every job, including ones copied from the previous attempt with identical timestamps. Concrete case: 46668978642 a2 `backend (0)` 142734752545 has the same 14:34:42Z to 14:49:48Z as a1's 142718652432. Required changes:
   - Task 1.1's extraction must dedupe by (job name, started_at, completed_at), or list only jobs whose `started_at` is after the attempt's `run_started_at`.
   - Correct the cancellation count. The proposal says "four times" and then lists five occurrences, including "46668978642 twice". There are four distinct cancelled shard-0 executions: 46708494300 a1, 46668978642 a1, 46709530217 a1 and 46719330950 a1. The design table's "a1+a2" entry must say a1.
   - Recompute the sample sizes ("13 main runs, 6 PR runs") as distinct executions. This committed .txt is the red evidence under C12, so it must not overstate.
2. **The D1 equivalence proof cannot run as written.** D1(b) compares `git show <base>:scripts/ci-prune-sbt-cas.sh` with the new script through `PRUNE_SBT_CAS_DUMP_DIR`. The base script has no such hook: its lists live in a `mktemp -d` directory that `trap ... EXIT` deletes. Fix one of two ways:
   - Name the baseline as the task 1.2 commit (instrumented only). Prove 1.2 equal to base separately: a `git diff` showing only additive lines, plus identical summary counts (`cas: total/kept/dropped/dangling`, `ac: total/kept/dropped`) from both in `report` mode on the same input.
   - Or run the base script with a wrapper that captures `$work` before the trap fires, and state exactly how.

   Either way, update task 2.1 to match.
3. **State the D3 projection now, not only after execution.** By D3's own formula and today's numbers, the selftest-carrying leg projects to about 766 s on a main push (48 + 47 + 653 + 18), over the 750 s trigger, whatever D1 achieves. Either:
   - accept in the design that a timeout raise (to about 16 min) is the expected outcome, with D1+D2 as the headroom work that keeps it small; or
   - justify a different worst-case test figure per leg than the single all-legs-slow run's 653 s.

   As written, the proposal's "Keep `timeout-minutes: 15` unless..." reads as the likely result when the arithmetic says otherwise.

### Non-blocking notes

- D1 picks the phase to fix from local measurement on a local cache with a different shape: 23k cas and 48k ac files, against CI's 1.6k and 19k. Push the task 1.2 instrumented, behavior-identical script first and read the per-phase lines from this PR's own canary prune on all four legs. That is CI-truth, costs one CI run, and removes the "local ratios" risk the design itself names.
- The worktree has no `backend/target/out`, and the main checkout's holds only 17 links and 1.4 MB, which is not representative. Task 1.3's local compile is required before any measurement. The CI target/out is about 421 MB with at least 1562 distinct CAS targets.
- The residual risk that the test step hits 637-653 s against the 660 s deadline is correctly recorded as out of scope. It belongs in the PR body as a follow-up candidate.
