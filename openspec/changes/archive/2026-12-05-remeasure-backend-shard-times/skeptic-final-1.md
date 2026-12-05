## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD e9ec4909a290ee4fdcd178299fef1bea3d93d5d5. Review base resolved live via resolve-review-base.sh: 6240a6653
(rc=0, same as the branch base; origin/main has nothing newer).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/remeasure-backend-shard-times/HEL-1936`.
- Main sample (AC 1): `gh run list --workflow ci.yml --branch main --event push` → 45 runs after 46797986177, all
  `completed`/`success`. I re-derived run 47475184120's per-leg test step from the jobs API myself: b0 611, b1 622,
  b2 540, b3 449 s. That matches main-timings.txt, and grep of main-timings.txt for `test=6xx` finds only 607/611/622/614.
  Worst main step is 622 s, so 660 s leaves 38 s (5.8 %). The verdict "no real headroom at 660 s, flake entry kept" is
  correct, and the PR evidence makes it stronger.
- PR sample, re-derived from `actions/runs/<id>/attempts/1/jobs`: 47475344955 backend (2) failure 664 s, and
  47471959898 backend (3) success 645 s. The 664 s job log (main-checkout scratch `pr-47475344955-b2.log.txt`) reads
  `ci-sbt: deadline 660s exceeded -- capturing diagnostics` at 04:04:11, then `sbt did not finish within its 660s
  in-step deadline`. The run was still progressing: about 224 suite headers had printed and tests were still logging.
  **664 s is therefore a censored value.** The leg was killed, so its real completion time is unknown and is at least
  660 s. See finding 1.
- Deadline change (AC 3): ci.yml:349 has `--deadline 720`. Comments are updated in place, and `wc -l` is 962 before and
  after. The arithmetic is checked: 720 + ~33 = ~753 < 780 s step bound; 106 + 753 + 31 = 890 and 106 + 780 + 31 = 917
  < 960 s job bound. The worst PR pre-step is 95 s, which is below the main 106 s. Job and step `timeout-minutes` and the
  matrix are unchanged. No other live script or workflow states 660 s for the backend.
- Weights regeneration is sound and reproducible:
  - I downloaded artifact 15928847627 (run 47510283000 shard 2) by id and re-ran `extract-fresh-junit.py` with the step
    window from the jobs API (10:37:35-10:44:13). It kept 255 reports, and `diff -r` against the executor's extracted
    dir is identical.
  - Per-leg kept counts for all 3 input runs are 239/253/255/256 = 1003. The excluded run 47481072709 has
    238/251/254/254 = 997, so excluding it is correct.
  - I re-ran `gen-test-suite-weights.py --setup backend/project/test-suite-setup.tsv` over the three runs' dirs. The
    output is byte-identical to the committed tsv, and stderr reports `setup rows applied: 143 of 143`.
  - The tsv's 1003 names equal the 1003 suites in the real-build testGrouping dump (tg-after-*). A source scan
    (`class XSpec` in backend/src/test) also counts 1003, so there are 0 missing and 0 stale rows.
  - Spot-checked setup rows (ApiRoutesAclAndMeSpec 2.2, ApiRoutesPermissionsAndPublicSpec 2.7) against
    archive/2026-12-04-split-api-routes-test-files/evidence/per-class-setup-times.txt; both match.
  - D5b tables: after heaviest makespan 376.4 ≤ before 403.2. 376.4 + compile term 62.95 ≤ 480 s. I accept the stated
    caveat about the wide residual spread as honest.
- Generator test: `python3 backend/project/test_gen_test_suite_weights.py` → `Ran 5 tests ... OK`.
- Locale fix (reviewer note 3): `npm run selftest:ci-prune-sbt-cas` → all checks pass, including the comma-decimal case.
  I confirmed red independently: in a detached scratch worktree with the base `ci-prune-sbt-cas.sh` restored, the case
  fails with `size_before lap 409 ms`.
- Parity check (reviewer note 1): `npm run check:ci-sbt-guard` → ok, and `npm run check:ci-sbt-guard:selftest` → 7
  checks pass, mutations included. Both are wired in CI at ci.yml:70-71 through the chained npm scripts. The hook is
  untouched.
- File sizes: new and edited scripts are 65-242 lines. ci.yml does not grow.
- Shard-0 prune and saves (agent note): d2-prune-lines.txt shows `seconds=1..3` over 7 runs. That matches the summary.
- AC 4 (measurements in the PR): no PR exists yet (`gh pr list --head ...` → []). This is a delivery-time item.

### Verdict: REFUTE

The engineering is sound, and I agree with the decision: keep the flake entry and raise the deadline to 720 s, which is
the most the unchanged 780 s step bound allows. The problem is the evidence: it misstates how much margin 720 s gives,
and the evaluator repeated the error in evaluation-1.md:90-93 and evaluation-2.md:33. The orchestrator asked whether the
AC verdict is honestly evidenced. On this point it is not, and the error is cheap to fix.

### Change Requests

1. `evidence/measurement-summary.txt:51-53` states that 720 s "clears all of them by >= 56 s". That is false for the
   664 s leg (47475344955 backend (2)). That leg was stopped by the 660 s deadline: its log shows `deadline 660s
   exceeded`, the thread dump was captured, and the step failed. Its real duration is unknown and is at least 660 s, so
   720 s gives it at most 60 s and possibly none. Also, the label "healthy, still-progressing" cannot support a
   completion time. Rewrite the passage:
   - State that the 664 s value is a deadline stop, so the observation is censored.
   - State that the worst completed PR leg is 645 s (47471959898 b3). At 720 s that leaves 75 s (10.4 %), which is
     below D3's 90 s / 12.5 % threshold.
   - Conclude that the D3 threshold holds for the main sample only. In the PR sample it is not met, and for the
     deadline-stopped leg it cannot be shown at all.
2. `.github/workflows/ci.yml:336` says "a PR leg hit 664 s" next to "720 s leaves 98 s over 622 s". A reader will compute
   56 s of margin from that. Reword the line in place (no line-count growth) to say a PR leg was stopped by the 660 s
   deadline and another PR leg took 645 s, and that the 98 s figure covers main runs only.
3. The D11 driver statement and the PR body (AC 4, task 5.2) must say three things:
   - The headroom at 720 s is established for main runs only.
   - The only observed deadline hit in the sample is a PR leg. PR legs run hotter than main legs (645 s and ≥660 s,
     against 622 s on main).
   - Any later re-measurement that could justify dropping the known-flake entry must include PR legs. As written, D11
     invites dropping the entry after a main-only re-measurement at 720 s, which this evidence does not support.

### Non-blocking notes

- Gate defect, recorded: both evaluator rounds took the censored 664 s as a completion time ("leaves 56 s of
  headroom") without checking the job log. That failure needed no mtime evidence; it was a reading of a deadline-stopped
  value.
- `test-suite-setup.tsv` keeps rows whose setup is below 1.0. They are harmless under max(1.0, setup) and give an
  accurate record, so no change is needed.
- Task 5.2 (the PR's own CI legs within 720 s) is still open and must be recorded at Delivery.
