## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD c735dff76d6463209f274bb427ae9fd543f65db2. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **The four cancellations, from `gh api .../runs/<id>/attempts/1/jobs`.** Each is `backend (0)` with `cancelled`:
  - 46708494300: 18:36:20 to 18:51:42, 922 s.
  - 46668978642: 14:34:42 to 14:49:48, 906 s.
  - 46709530217: 18:11:02 to 18:26:06, 904 s.
  - 46719330950: 18:56:06 to 19:11:20, 914 s.

  These match proposal "Why" and the design table, which now correctly say attempt 1 and count four.
- **PR step breakdown, run 46668978642 a1, read from step timestamps.**
  - Shard 0: canary prune 164 s, selftest 45 s, test 638 s. It was cancelled in "Post Run sbt/setup-sbt", which matches the ticket.
  - Shard 2: prune 175 s, test 596 s, total 827 s.

  So shards 1-3 on PR also come within about 75 s of 900. The design targets this through D1 (the prune runs on every leg) and the every-leg headroom requirement. That is correct scope, not drift.
- **Raw tables re-read and the carried-over records spotted.** In `pr-timings.txt`, the 46668978642 a2 shard 0 row duplicates a1. The design's ranges hold for the distinct executions:
  - main shard 0 test 371-653 over 13 runs, pre 75-90;
  - PR pre 184-265 with prune 107-180 and selftest 44-47;
  - shards 1-3 test 290-637.
- **Workflow ground truth (`.github/workflows/ci.yml` 211-376).**
  - The job bound is 15 min and the step bound is 13 min, with `--deadline 660`.
  - The canary runs on every PR leg; the selftest is `matrix.shard == 0`; the main-only prune and both saves run on shard 0.
  - The budget comment ("87 + 780 + 10 = 877 s") is stale. Task 2.4 rewrites it.
- **The round-1 change requests are resolved.**
  - CR1: task 1.1 and D5 now dedupe by (job name, started_at, completed_at), and the counts are restated as distinct executions.
  - CR2: the baseline is now the task 1.2 commit. The 1.2 commit is proven equal to base by an additive-only diff plus identical summary counts. The 2.1 rewrite is proven equal to 1.2 by byte-identical `keep`/`cas_drop`/`ac_drop` dumps. That chain is runnable because the base script's `$work` is trap-deleted, and the dump is opt-in and never set in CI.
  - CR3: D3 now states the 15 to 16 min raise up front, as the expected outcome.
- **D3 safety.**
  - A hang is still stopped at about 690 s by the deadline, and the 13 min step bound is unchanged.
  - With a fast prune, a hung PR leg comes to about 100 + 780 + 20 = about 900 s, against 960 s. That is better than today, where a hung PR leg overruns 900 s.
  - 16 min stays within the "2-3x typical" requirement.
- **D2 references, from grep.** The selftest's shard binding appears only at `ci.yml:307-311` and `scripts/ci-sbt.selftest.mjs:3`. The other "shard 0" hits concern saves or the sbt composition report and correctly stay. The selftest still runs once per CI run, in a gating leg.
- **Guarantees.** Nothing the ticket forbids is weakened: no tests are dropped, the main save and its prune stay, and the canary stays on every leg. The modified capability `backend-ci-test-execution` exists in `openspec/specs/`.

### Verdict: CONFIRM

### Non-blocking notes

1. **The D3 arithmetic for PRs omits the moved selftest.** After D2, shard 3 on a PR carries both the canary prune and the selftest. Its worst case is about 45 (non-prune pre) + prune + 47 + 653 + 18 = about 763 s + prune. The design says "PR legs <= ~750". The main-side worst pre for shards 1-3 is 54 s, not 48 (that was shard 3's own worst), and the worst post is 21.
   - The 150 s target at 960 s holds only if the rewritten prune takes at most about 45 s on CI.
   - Task 3.3 should check that explicit prune budget rather than the looser "~10 s" assumption.
2. **The suggested mutation for task 3.2 may survive the current selftest.** Its only non-CAS symlink (`scripts/ci-prune-sbt-cas.selftest.mjs:127`) targets `elsewhere.txt`. The `^sha256-...` name filter rejects that file anyway, so dropping the CAS-dirname check would not turn it red.
   - Add a fixture whose link targets a `sha256-<hex>-<n>`-named file outside `v2/cas`, then run the mutation.
   - If the mutation stays green, that is a missing test, not a passed check.
3. **Write dumps and phase output only to the scratch dir.** `PRUNE_SBT_CAS_DUMP_DIR` and the phase-measurement output belong under `/home/matt/Development/helio/.concertino/scratch/HEL-1926/`. `TMPDIR` must point to the C13 scratchpad exception. Run `report` mode only against the real `~/.cache/sbt`.
4. **Persist the per-phase lines from CI.** The PR's own canary run, on four legs, is the authoritative per-phase measurement. Keep the 1.2 instrumentation in the shipped script so that run reports them.
