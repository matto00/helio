# HEL-2210 measurement (tasks 1.1-1.4; the CI proofs append below)

All timings come from real CI job logs and JUnit artifacts (`gh api`), never from this desktop; the local probe only
counts recompiled sources. Scripts are in this directory and are reusable: `leg-timings.sh`, `profile-run.sh`,
`fetch-junit.sh`, `repack.py`, `predicted-legs.py`. Runner outputs are saved whole (`*.txt`, `*.tsv`, `probe/*.log`).

## D5 / task 1.1: which change recompiles every test source (local probe, `probe/*.log`)

Detached scratch worktree at `a7a4c4c5d`, `nice -n 19 sbt -J-Xmx3g -batch "Test/compile"`, one edit at a time, the edit
reverted before the next. The test tree is now 1,489 sources (the planning sample said ~1,441; it grew).

| Probe | Edit | Main sources recompiled | Test sources recompiled | Log |
| --- | --- | --- | --- | --- |
| A | `backend/build.sbt` setting (`Test / javaOptions` entry) | 0 | 0 | probe-A-build-sbt-setting.log |
| B | `backend/project/LocalJvmHeap.scala` (meta-build edit) | 0 (meta-build only) | 0 | probe-B-project-scala.log |
| C | dependency added to `libraryDependencies` | 0 | 0 | probe-C-dependency.log |
| D | new member on `UserId` (used by 492 test files) | 1 | 0 | probe-D-main-member.log |
| D2 | `UserId`'s declared parents changed (`extends AnyVal with java.io.Serializable`) | 1 + 225 + 97 | **1,489 (all)** | probe-D2-main-parent.log |
| E | body of a public method in `UserAndTokenModels.scala` | 1 | 0 | probe-E-main-body.log |

Finding: sbt/zinc recompiles every test source when a widely used main type's declared API changes (its parents, here),
because the test sources depend on it by inheritance; settings, dependency, meta-build edits, new members and body
edits do not. HEL-527's runs (1,429-1,441 test sources) are that case: a change to a core model's API. This is
inherent to incremental compilation, not a defect to fix here (the fix would be to stop editing core types, which is
not controllable); the work therefore goes into making the recompile cost fall once, outside every leg's deadline
(D1-D3), and into the leg split (D4). The cheapest full-recompile trigger for the D7a proof is probe D2's edit.
(`probe-0*` are the baseline/revert compiles: a CAS hit, 0 sources.) Note the disk-cache hits in these logs come from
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
- (ii) is measured on CI proof runs (below).
