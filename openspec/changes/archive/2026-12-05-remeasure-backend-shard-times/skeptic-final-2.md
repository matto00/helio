## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD d8ae3c3744a2f4b7306c64efb21f9485c3608765. I resolved the review base live with
`resolve-review-base.sh <wt> main origin`: rc=0, 6240a6653. After `git fetch`, origin/main is still 6240a6653, and the
newest main ci.yml push run is still 47510283000, so no newer runs have joined the sample. No UI changes, so I skipped
step 4 (no servers started).

### What I verified (with evidence)

- **Spawn-cwd guard.** `READY ambient=/home/matt/Development/helio branch=task/remeasure-backend-shard-times/HEL-1936`.
- **AC1, measurement.** I read the jobs API myself (`actions/runs/<id>/attempts/1/jobs`, Compile and test
  completed−started):
  - Run 47475184120: b0 611, b1 622, b2 540, b3 449. The worst main step is 622 s.
  - `evidence/main-timings.txt` has 183 executions, and its top three `test=` values are 611/614/622. This matches the
    summary.
  - At 660 s the margin is 38 s (5.8 %), so there is no real headroom. That verdict is correct.
- **Round-1 CR1, censored PR leg.**
  - Run 47475344955 backend (2) attempt 1 is a failure at 664 s. I pulled its job log myself (scratch
    `sk2-b2.log.txt`). Line 69068 reads `ci-sbt: deadline 660s exceeded -- capturing diagnostics`, and line 69075 reads
    `sbt did not finish within its 660s in-step deadline`.
  - Attempt 2 of the same leg succeeded in 466 s, as the summary states.
  - Run 47471959898 backend (3) succeeded in 645 s. At 720 s that leaves 75 s (10.4 %).
  - `evidence/measurement-summary.txt` now says all of this: the 664 s leg was a deadline stop with real duration ≥ 660 s,
    the worst completed PR leg is 645 s, the PR legs fall below the D3 threshold, and the threshold is met for main only.
    Resolved.
- **Round-1 CR2.** `ci.yml:335-337` now reads "720 s leaves 98 s, main only; a PR leg was stopped by the deadline and
  another took 645 s". No reader can derive a 56 s figure from it. Resolved.
- **Round-1 CR3.** design.md D11 now says three things. First, headroom at 720 s is established for main runs only.
  Second, the only deadline hit was a PR leg, and PR legs run slower. Third, a later re-measurement that could justify
  dropping the flake entry must include PR legs. Resolved at the design level. The PR body is a Delivery item (see
  notes).
- **AC3, deadline change.**
  - The step runs `--deadline 720` (ci.yml:349).
  - `wc -l` gives 962 for ci.yml at both the base and HEAD.
  - Job and step `timeout-minutes` and the matrix are unchanged.
  - The arithmetic holds: 720 + ~33 = ~753 < 780; 106 + 753 + 31 = 890 < 960; 106 + 780 + 31 = 917 < 960.
  - A grep of the live tree (archives excluded) finds no other reference to the backend's 660 s deadline. The remaining
    `660` hits are unrelated test and spec text.
  - The new lines over 120 characters match lines that already existed, and Prettier is clean on every touched file.
- **Weights regeneration (reviewer note 2), reproduced byte-for-byte.**
  - I re-ran `gen-test-suite-weights.py --setup backend/project/test-suite-setup.tsv` over the three input runs' extracted
    dirs. The output is IDENTICAL to the committed tsv, and stderr reports `setup rows applied: 143 of 143`.
  - The per-leg kept counts are 239/253/255/256 for each run.
  - I extracted an artifact the round-1 review did not check: 15921296846 (run 47492690829, shard 1). I downloaded it by
    id and used the step window from the jobs API (07:11:23-07:17:13). `extract-fresh-junit.py` kept 253, and
    `diff -r` against the executor's dir is SAME.
  - My own source scan of `backend/src/test` (package plus `class *Spec|Test|Suite`) yields 1003 suites. `comm -3`
    against the tsv names is empty, so there are 0 missing and 0 stale rows.
  - I spot-checked two setup rows against the archived evidence. DataSourceRoutesImageRefreshDeleteSpec is 2.0 and
    PipelineRunServiceLaneAwarePreviewSpec is 1.8; both match.
  - TestShards.loadWeights skips `#` lines, so the new header format is safe.
- **Generator flag.** `python3 backend/project/test_gen_test_suite_weights.py` gives `Ran 5 tests ... OK`. The diff keeps
  the old behaviour when `--setup` is absent.
- **Locale fix (reviewer note 3).**
  - `npm run selftest:ci-prune-sbt-cas` passes, and the comma-decimal case RAN (it was not skipped).
  - I checked red independently. In a detached scratch worktree at HEAD, with the base `ci-prune-sbt-cas.sh` restored,
    the case FAILS with `size_before lap 407 ms`. I removed the worktree afterwards.
- **Selftest-leg parity (reviewer note 1).**
  - `npm run check:ci-sbt-guard` prints `check-ci-backend-selftest-leg: ok`.
  - `npm run check:ci-sbt-guard:selftest` shows all mutation cases failing as intended: leg list extended, condition
    changed or removed, step missing, matrix not a literal list, no backend job.
  - I read the check script. It is not vacuous: it compares the `if: matrix.shard == N` value with the max of the
    backend matrix list.
  - It is wired through the chained npm scripts that CI already runs. The hook is untouched.
- **Agent note on shard-0 prune and save.** The summary's D2 table (prune 1-3 s, saves 3-11 s over 7 runs) is consistent
  with the committed `d2-prune-lines.txt`.
- **File sizes.** All new and edited scripts are between 65 and 242 lines. No frontend or backend/src changes.

### Verdict: CONFIRM

All three round-1 change requests are fixed in the artifacts, not just reworded around. Every load-bearing claim I
re-derived from ground truth holds:
- the jobs API timings;
- the deadline-stop log;
- the byte-identical regeneration;
- the independent artifact extraction;
- the suite-set equality;
- the red-then-green locale case.

The decision follows from the evidence. 660 s has no headroom. 720 s is the most the unchanged step bound allows, and
it clears the threshold on main only. The known-flake entry therefore stays, and the driver is told why.

### Non-blocking notes (Delivery must still do these)

- AC4 and task 5.2 are open, because no PR exists and the branch is not pushed. The PR body must carry:
  - the measurement tables;
  - the D11 statement (main-only headroom, a PR leg was deadline-stopped, any future re-measurement includes PR legs);
  - the PR run's own backend legs, labelled as a PR run;
  - whether the runner log shows the comma-locale case running or skipping.
- A PR leg over 720 s would turn CI red, so the pass condition enforces itself.
- No gate defect found this round. No mtime-based evidence was relied on.
