## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed HEAD 695f33bd730f4fc7bf86d461b7b6f0a8429830d8 against merge base 2769a5ba2.

### Phase 1: Spec Review — PASS
Issues: none.
- Five legs are set in `ci.yml` (`shard`, `max-parallel`, selftest on leg 4). The shard count follows `strategy.job-total`. No other place in the repo states a live count of four.
- C1 honored: the only `backend/` files changed are the weights file and one docstring. There is no test, limit, fork or e2e matrix change.
- C2 (each leg under 720 s) and tasks section 4 stay open until the PR's CI run, as planned.
- The last criterion (slowest main leg under about 650 s over 5 runs) can only be read after the merge. The ticket says so.

### Phase 2: Code Review — PASS
Issues: none blocking. My own runs:
- **Weights reproduce.** I re-extracted all 20 JUnit artifacts from the saved zips; they equal the reports used. All five runs are main push runs, with all four backend legs green on attempt 1. The recorded command plus `extra-rows.tsv` gives a file byte-identical to the committed one, with 143 of 143 setup rows and no duplicate names. HEL-604's 22 rows equal its branch.
- **Exactly once at the merged HEAD.** The real build (`Test/testGrouping`, shard 4 of 5, which verifies all five shards) exits 0. It discovers 1,452 suites. A port of `TestShards.lpt`, which matches all five real-build leg lists in `green-five-legs.txt`, gives legs of 287, 292, 291, 291 and 291 suites: total 1,452, distinct 1,452, equal to the discovered set. No suite lacks a weight. Weight per leg is 950-951 s, about 527 s projected at x1.11 and 646 s at x1.36.
- **Red evidence.** The dropped-suite and two-legs mutations each exit 1 through `build.sbt` and name `DraftPreviewHeapSpec`. The guard selftest was red against the unchanged guard.
- **Checks.** `check:ci-sbt-guard`, `check:ci-complete-needs`, both selftests, the generator's 5 tests, Prettier on the changed files, `openspec validate --strict` and `check:openspec` all pass.
- **Full backend suite.** I did not repeat it. The executor's `testfull.log` (before the merge with 2769a5ba2) shows 1,447 suites, 15,591 passed and 1 failed: `WideRowRunSameHashSpec` "control".
  - The failure cannot come from this diff. With no shard variables `build.sbt` takes the `None` branch and never loads the weights, and no Scala source changed.
  - It is a CPU-ratio check: 670 ms against 720 ms (0.93, allowed 0.80) in the full run, and 140 ms against 550 ms (0.25) in the executor's run of it alone.
  - The PR's CI is the full-suite gate, and it is the first run of the five HEL-2264 suites with this packing.

### Phase 3: UI Review — N/A
No UI trigger file changed.

### Overall: PASS

### Non-blocking Suggestions
- `WideRowRunSameHashSpec` "control" depends on what ran before it in the same JVM: the ordinary pivot run cost 670-750 ms in the full run and 140-170 ms alone. Sharded CI does read the weights, so this change gives the spec new JVM neighbours (it is now on leg 3). Look at its ratio in the PR's CI log, not only its pass. Follow-up: BUG, flaky test, not caused by this change.
- The regeneration note says CI keeps the JUnit artifacts for 14 days, so the weights can be reproduced from CI only until then.
