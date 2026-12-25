## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 695f33bd730f4fc7bf86d461b7b6f0a8429830d8 against the live base 2769a5ba2 (equal to origin/main after a fetch).

### What I verified (with evidence)

- **Scope (C1).** The diff touches `ci.yml`, `MISTAKES.md`, the weights file, one docstring, the leg guard and its selftest,
  and the change directory. `TestShards.scala`, `build.sbt` and `backend/src` have no diff. The 840 s limit, the fork count
  and the e2e matrix are unchanged.
- **AC1, five legs, disagreement fails.** `shard: [0..4]`, `max-parallel: 5`, selftest on leg 4; the shard count follows
  `strategy.job-total`. I ran `check:ci-sbt-guard` (rc 0) and its selftest (rc 0, 9 of 9 leg-guard cases). The selftest mutates
  the real `ci.yml`; `red-leg-guard.txt` shows the two max-parallel cases failing on the old guard. The guard's consumer is
  the `frontend` job. `check:ci-complete-needs` also passes. A `git grep` found no other live "four backend legs" value.
- **AC2, weights.** I queried attempt 1 of all five runs with `gh`: all on main, all four backend legs `success`, and all 20
  step times equal `before-profile.txt`. I re-ran the recorded generator command plus `extra-rows.tsv`: byte-identical
  (`cmp`) to the committed file, setup rows 143 of 143, no duplicate names. HEL-604's 22 rows equal its branch. The five
  HEL-2264 suites, now on main by the merge, each have a row under their exact file name. Generator tests: 5 run, OK.
- **AC3, exactly once.** The build check fails for a dropped suite and for a suite on two legs, naming
  `DraftPreviewHeapSpec` each time (`red-exactly-once.txt` lines 113 and 224). My own port of `lpt` over the 1,447 names the
  build listed gives the same five leg sizes as the real build (285, 291, 290, 291, 290). With HEL-2264's five suites:
  1,452 suites, legs 287, 292, 291, 291, 291.
- **AC4, profile.** Recomputed: 950-951 weight-seconds per leg at this head, 999-1,000 with HEL-604. Inside each leg the
  four fork groups are also even (237-238 s, 249-251 s), so `DraftPreviewHeapSpec` (202 s) does not unbalance a leg and
  "half the weight" is the right model. Projection with HEL-604: 555 s median, 680 s on the slowest runner seen.
- **AC5** can only be read after the merge, as the ticket states. C2 (720 s) is open until the PR's CI run, as planned.
- Prettier on the changed files and `openspec validate --strict` pass.

I did not re-run the full backend suite. The executor's unsharded run had 15,591 passed and 1 failed
(`WideRowRunSameHashSpec`). No Scala source changed and an unsharded run does not use the weights, so this diff cannot have
caused it. The PR's CI is the full run of this head.

### Verdict: CONFIRM

This confirms the change for opening the PR. The merge still needs task 4: green CI and every backend leg under 720 s.

### Non-blocking notes

- `WideRowRunSameHashSpec` "control" compares CPU times and the new packing gives it new JVM neighbours. If it fails in the
  PR's CI, do not simply re-run: the packing is deterministic, so a failure could repeat on main.
- With HEL-604 the slowest-runner projection (680 s) is above the ticket's "about 650 s". The design says so; report it with
  the five-run reading after the merge.
- HEL-2263 plans 17 e2e legs. With five backend legs that is 22, over the 20-job account limit, so some legs will queue. That
  change must also update the "backend 5 + e2e 14 = 19" sums in `ci.yml` and `MISTAKES.md`.
