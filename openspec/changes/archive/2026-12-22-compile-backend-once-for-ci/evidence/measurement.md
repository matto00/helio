# HEL-2210 measurement (tasks 1.1-1.4; the CI proofs append below)

All timings come from real CI job logs and JUnit artifacts (`gh api`), never from this desktop; the local probe only
counts recompiled sources. Scripts are in this directory and are reusable: `leg-timings.sh`, `profile-run.sh`,
`fetch-junit.sh`, `repack.py`, `predicted-legs.py`. Runner outputs are saved whole (`*.txt`, `*.tsv`, `probe/*.txt`; the probe files are the runner's `.log` files copied verbatim to `.txt`, because `*.log`
is gitignored).

## D5 / task 1.1: which change recompiles every test source (local probe, `probe/*.txt`)

Detached scratch worktree at `a7a4c4c5d`, `nice -n 19 sbt -J-Xmx3g -batch "Test/compile"`, one edit at a time, the edit
reverted before the next. The test tree is now 1,489 sources (the planning sample said ~1,441; it grew).

| Probe | Edit | Main sources recompiled | Test sources recompiled | Log |
| --- | --- | --- | --- | --- |
| A | `backend/build.sbt` setting (`Test / javaOptions` entry) | 0 | 0 | probe-A-build-sbt-setting.txt |
| B | `backend/project/LocalJvmHeap.scala` (meta-build edit) | 0 (meta-build only) | 0 | probe-B-project-scala.txt |
| C | dependency added to `libraryDependencies` | 0 | 0 | probe-C-dependency.txt |
| D | new member on `UserId` (used by 492 test files) | 1 | 0 | probe-D-main-member.txt |
| D2 | `UserId`'s declared parents changed (`extends AnyVal with java.io.Serializable`) | 1 + 225 + 97 | **1,489 (all)** | probe-D2-main-parent.txt |
| E | body of a public method in `UserAndTokenModels.scala` | 1 | 0 | probe-E-main-body.txt |

Finding: sbt/zinc recompiles every test source when a widely used main type's declared API changes (its parents, here),
because the test sources depend on it by inheritance. What the probe tried and found NOT to do it: one `Test /
javaOptions` setting, one added dependency, one `project/*.scala` edit, one new member and one method-body change.
Compiler-option changes (e.g. `scalacOptions`) were not probed and are expected to invalidate everything. HEL-527's runs (1,429-1,441 test sources) are that case: a change to a core model's API. This is
inherent to incremental compilation, not a defect to fix here (the fix would be to stop editing core types, which is
not controllable); the work therefore goes into making the recompile cost fall once, outside every leg's deadline
(D1-D3), and into the leg split (D4). The cheapest full-recompile trigger for the D7a proof is probe D2's edit.
(`probe-0*.txt` are the baseline/revert compiles: a CAS hit, 0 sources.) Note the disk-cache hits in these logs come from
this desktop's shared sbt CAS, which is why the baseline is instant; CI's cold compile is measured in the proofs.

## Where the time goes (tasks 1.2; D5 evidence)

Source tables: `planning-main-leg-timings.tsv` (40 main runs, 2026-12-16..22) and `hel527-pr-leg-timings.tsv` (PR runs
50739975620, 50747093058, 50762362004, 50778577156 of HEL-527: attempt column shows the reruns).

- Sample: 216 distinct leg executions; 4 stopped by the 840 s deadline with every test green: 2 on main (50258200911 leg
  2, 561 sources, 221 s pre-test; 50786743972 leg 2 attempt 1, 301 s pre-test) and 2 on HEL-527's PRs (50739975620 leg
  1, 294 s; 50747093058 leg 0, 302 s, both 1,429-1,430 sources).
- Compile is the cause of the stops: with a full test recompile, pre-test time is 134-310 s (before the first suite
  line); the test execution itself ("Run completed") is 354-690 s. Example, 50786743972 attempt 2 (full recompile,
  `before-profile-50786743972-full-compile.txt`): main compile ~55 s, test compile 137-159 s, tests 438-462 s.
- Tests alone are not the cause: max "Run completed" over the 198 main leg rows is 690 s (50082974061 leg 2, 2026-12-17);
  with the 31 s boot that is 721 s, the only measured leg over 720 s. HEL-527's PR rows max at 566 s.
- The split is uneven: the old weights file holds 1,004 of the ~1,274 suites (the rest weigh the median), and its
  packing, measured with the new weights, is 939 / 868 / 1,000 / 916 s of suite weight (`predicted-legs.txt`); the new
  weights pack to 931 / 930 / 931 / 930 (max-min 1 s). Legs 0 and 2 averaged ~60 s over legs 1 and 3.

Before-profile of an exact compile-cache hit (main run 50959858033, `before-profile-50959858033.txt`): setup 20-31 s,
dependency resolution + sbt boot 19-28 s, compile 5-9 s, test compile 0, test run 398-592 s; 14,193 tests succeeded by
ScalaTest ("Tests: succeeded"), 14,209 by JUnit `tests=` attribute over the same 1,274 suite reports (JUnit counts the
skipped/ignored too; the per-leg counts are in the file). The 20 slowest suites are listed there (the slowest,
`DraftPreviewHeapSpec`, is 183 s in one forked group).

## D4 / task 1.3: weights regenerated

`python3 backend/project/gen-test-suite-weights.py --setup backend/project/test-suite-setup.tsv <run>=<dir> ...`, over
fresh JUnit (`extract-fresh-junit.py`, `fetch-junit.sh`) of the three most recent green main runs, each attempt 1 with
all four legs successful: 50959858033, 50951827158, 50941895767 (`setup rows applied: 143 of 143`). The file now holds
all 1,274 suites (was 1,004). Predicted per-leg totals: `predicted-legs.txt`.

## D6 / task 1.4: pass/fail checks (method in design D6; `repack-d6iii.txt` is the runner output)

- (i) Projected heaviest leg after rebalancing, for the three D4 runs: 555 s (50941895767), 490 s, 542 s (JUnit sum
  repacked with the new weights, times the run's JUnit-to-"Run completed" ratio, plus the 31 s boot); the worst over all
  40 sampled runs is 636 s. Limit 720 s: **PASS**.
- (iii) Historical tail: 40 sampled runs, 160 legs, all repacked with the old and the new weights. Legs over 720 s:
  measured on the old layout 1 of 159 completed legs (50082974061 leg 2, 721 s); repacked with the OLD weights 0 (max
  718 s); repacked with the NEW weights **0** (max 636 s): **PASS**. Coverage and the runs that cannot be fully
  repacked: all 40 runs' JUnit were retained (14 days; earliest sample 2026-12-16 expires about 2026-12-30). Two runs had
  a leg stopped at the deadline: 50786743972 (leg 2, attempt 1; its attempt-2 rerun completed and its reports and
  timing are used, so the run is fully covered) and 50258200911 (leg 2, its only attempt, stopped at 840 s: that leg's
  275 reports miss ~30 suites, so that run is under-covered: its ratio comes from the three completed legs and the
  repack runs over the suites that were reported; it is counted as 0 over 720 s but is the one sample whose result is
  indicative rather than complete).
- (ii) every leg of the three full-recompile proof runs: **PASS**, see below (worst 611 s).

## CI proofs (tasks 3.1, 4.3, 4.4) on the scratch PR #1556 (closed unmerged, branch deleted)

The scratch branch held this change plus scratch-only commits; the real branch was never pushed. Raw per-run files are
`proof-run-*.txt` (`proof-run-summary.sh`: step times from the jobs API, milestone log lines only).

### Hang proof (D7b), run 51062527604 (`hang-proof-compile-job-milestones.txt`, `hang-proof-run-51062527604-jobs.tsv`)

Scratch commit: compile step `--deadline 60` with `eval Thread.sleep(600000L)` before `Test/compile`. Result:
`ci-sbt: deadline 60s exceeded -- capturing diagnostics`, `ci-sbt-diag: ... thread dump via jcmd (610 lines) ->
threads-2542.txt`, the step failed, `Upload sbt hang diagnostics` ran and the artifact `sbt-diagnostics-backend-compile`
(7,093 bytes) exists, `backend (0..3)` were skipped (no test leg ran), `ci-complete` failed (its `needs` carried the
failed `backend-compile`). The heap proof line printed `3221225472`. In that run `e2e (8)` was also cancelled (a
job-timeout cancel; unrelated to this change, e2e jobs do not need `backend-compile`).

### Full recompile (D7a), run 51068027883, three consecutive green runs plus a single-leg re-run

Scratch commit: `UserId`'s parents changed (probe D2: recompiles every test source) AND a scratch compile-cache key
prefix so nothing is restored (the worst case: both main and test sources compile cold). The compile job logs
`compiling 951 Scala sources ... classes` and `compiling 1489 Scala sources ... test-classes` in every run. Each leg's
"Compile and test" step, in seconds, against the 840 s deadline (headroom rule: <= 720 s):

| Run | leg 0 | leg 1 | leg 2 | leg 3 | worst | compile job step (cold) | legs' sources compiled |
| --- | --- | --- | --- | --- | --- | --- | --- |
| attempt 1 (push) | 469 | 416 | 597 | 527 | 597 | 313 | 0, 0, 0, 0 |
| attempt 2 (`gh run rerun`) | 602 | 611 | 482 | 546 | 611 | 192 | 0, 0, 0, 0 |
| attempt 3 (`gh run rerun`) | 461 | 412 | 584 | 452 | 584 | 217 | 0, 0, 0, 0 |

D6(ii): worst leg 611 s of 840 s, 229 s of headroom, 109 s under the 720 s line: **PASS** on all 12 leg executions. The
three runs were consecutive, same code (attempts of one run). The legs' own `Warn if this leg recompiled` step printed
"compiled 0 Scala sources of helio-backend, as intended" for every leg. Compile job heap line: `ans: Long = 3221225472`
in every run's compile job and every leg. Hand-off cost (per run files): pack 1-4 s, upload 4-6 s, per-leg download 5-20 s,
unpack 4-6 s, 0 dangling symlinks; archive 430 MB (`sbt-cache.tar.zst`) + 44 MB (`target-out.tar.zst`).

Single-leg re-run (attempt 4, `gh run rerun --job <backend (1)>`, `proof-run-4-...`): the leg found the attempt-3 hand-off
without re-running `backend-compile`, compiled 0 sources, step 465 s.

Expired hand-off (task 2.3, note 5; `expired-handoff-leg-rerun-milestones.txt`): the attempt-3 artifact
`backend-compiled-51068027883-3` was deleted through the API and `backend (0)` re-run alone (attempt 5): the download
step failed (`Artifact not found for name: backend-compiled-51068027883-3`, its outcome failure with
`continue-on-error`), then the dedicated step printed `##[error]The compile output artifact
'backend-compiled-51068027883-3' could not be downloaded (expired after 7 days, or missing). Re-run the backend-compile
job too ...` and failed the leg; `Unpack` was skipped.

In attempt 3 (carried into attempts 4 and 5) `e2e (6)` failed and `e2e (8)` was cancelled after 25.3 minutes, the 25-minute
job timeout (neither needs this change; not re-run, the scratch run had served its purpose; named here, not in the
table). Attempts 1 and 2 were green end to end. All four backend legs were green in
every attempt.

### Bounds, task 3.1 (arithmetic is in the `backend-compile` job comment in ci.yml)

Worst cold compile step 313 s (192 and 217 s on the other two; no compile-cache match in any of them) -> deadline 480 s
(+53%; widened from 420 s by the orchestrator because three cold samples with a 1.6x spread, and HEL-527's PR legs
projecting a worst case near 310-365 s, back 420 s thinly), 480 + ~33 s capture/grace = 513 s < 10 min step bound; ~45 s pre-steps + 600 s step bound +
~85 s post-steps (pack/upload ~15 s, main-only prune + saves ~60 s, diagnostics ~10 s; the last two estimated from the
previous layout's measured shard-0 figures) = ~730 s < 15 min job bound. The proofs ran with the provisional wider
bounds (deadline 1080 s, step 20 min, job 30 min); the final bounds, and the PR prune canary in the compile job (skipped in
the proofs by the scratch cache prefix), are first exercised by the PR's own run, which must be green before merge. The
first `main` run after merge is the second check on the 480 s deadline. The main-only
prune and saves can only be observed on the first `main` run after merge (named in the PR).

### After-profile (`after-profile-51068027883-attempt3.txt`)

Per-phase seconds per job; the compile job's compile/test-compile columns there are coarse (they match the meta-build's
5-source compile first), the real compile figures are in the `proof-run-*` files above. Tests: 14,193 succeeded by
ScalaTest (3,954 + 3,141 + 3,146 + 3,952) = the before-profile's 14,193 (no tests added or removed); JUnit `tests=`
14,209 over 1,274 reports, equal to before. Per-leg suite counts are 313/320/321/320 (before 309/322/322/321: the legs now
hold the new packing). The 20 slowest suites are in the file; `DraftPreviewHeapSpec` (178 s) is still the single
heaviest.

Observation for the owner: the legs are even in suite weight (931/930/931/930) but not in wall time (leg test run 389-554
s in attempt 3; which leg is heaviest changes between attempts: runner variance and forked-group timing, not the weights).
All legs stay inside the 720 s headroom line in every sample (worst 611 s).
