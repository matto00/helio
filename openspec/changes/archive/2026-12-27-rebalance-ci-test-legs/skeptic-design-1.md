## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
- Prior reports: `prior-reports.sh` printed `READY count=0`.
- Reviewed at HEAD 19936da84d28a37415ca90b67a0a80dc6b58e832, artifacts uncommitted in the change directory.
- Run list (gh): all eight backend runs are push runs on main. 51907297012 and 52001111270 ended on attempt 2, but only an
  e2e leg failed on attempt 1, so D1's "five green groups on attempt 1" holds.
- e2e table: re-ran `e2e-shard.mjs weights --list` on the 54 artifact directories. 344 files, 344 rows, median 54.5, 75th
  percentile 94 (rank rule of D3), planned spread 3 s at 14 legs and 2 s at 17. D2 and the e2e half of D3 hold. The six
  specs average 64 s: holds.
- 4.8 s for the 173 suites without a row: 835 s / 173, from the archived HEL-2267 design. Holds.
- Spec deltas: compared with the live specs. The three MODIFIED requirements keep every existing scenario.
- The tooling claims of D4 and the gate-chain checklist match `reports.mjs`, `commands.mjs`, the selftest and `ci.yml`
  (`run` takes the count from `strategy.job-total`). HEL-2264 is merged, so dropping its hand-made rows is safe.
- Backend model: checked against real step times and re-fitted (Change Request 1). It does not hold.

#### Backend model, checked
`an.py` alternates "group speed" and "suite seconds". The answer depends on how long and with which average it iterates.
Seconds per group for the current table, same eight runs (scratch script `skep.py`):

| Estimator                                  | Groups 0 to 4                  |
| ------------------------------------------ | ------------------------------ |
| Design (median, stopped at 30 iterations)  | 993, 966, 1060, 1126, 957      |
| Same, 1 iteration                          | 1054, 1009, 996, 1024, 1006    |
| Same, 300 iterations (not converged at 30) | 990, 963, 1064, 1145, 947      |
| Mean, 300 iterations (same at 2000)        | 1022, 988, 1079, 1037, 994     |
| Plain eight-run mean, the method D1 picks  | 1042, 1030, 1002, 1037, 1004   |

Measured, from `jobs-helio.json` (36 five-group runs with all five groups green, `skep2.py`; step times from the jobs API):
- Mean job time per group: 668, 666, 627, 641, 677 s. Group 3, said to carry the most (1126 s), was the slowest in 3 of
  36 runs; group 4, said to carry the least (957 s), in 8.
- Slowest test step over 700 s: 2 of 36 runs (52052719561 at 790 s, 52046655965 at 752 s, both pull requests that add
  suites), and 0 of the 8 main runs. The design's table says 41%.
- Median slowest step of the eight main runs: 641.5 s. The design's table says 682.

Replaying the eight runs with the planned table and each group's own fitted speed gives 2 of 8 over 700 s with the
design's estimator and 1 of 8 with the converged mean one. It was 0 of 8 before.

### Stated selection criterion
"even groups in measured seconds, a safe guess for new tests, one place to change the leg count."

### Verdict: REFUTE

The tooling plan and the e2e half are sound. The backend figures and the leg-count conclusion are not, and the owner is
to settle the CI layout from them.

### Change Requests
1. **design.md Context, "Backend": the table and the two conclusions under it are not supported.**
   a. "With each group's runner speed divided out, the five groups carry 993, 966, 1060, 1126 and 957 s" is one reading of
      an estimate that moves by up to 100 s per group with the averaging choice and had not converged. By the plain mean
      that D1 selects, today's groups are already within 40 s (1002 to 1042).
   b. "Runs over 700 s: 41%" for today is contradicted by measurement: 2 of 36 complete five-group runs, 0 of 8 on main.
      Put the measured counts first and either calibrate the model until it reproduces them or drop the odds, for the
      fresh five-group and six-group rows too.
   c. The "fresh" rows (1020 to 1021) judge a split on the same numbers it was packed with, and it is not the table that
      will ship. Use the planned table (1008 to 1043 by the design's own judge) or the hold-out in `backend-model.txt`
      (984 to 1046).
   d. Restate "a rebalance cuts the worst case by about 80 s but cannot hold 700 s in five groups" to match. The data
      support: the groups are already nearly even, the gain is small, it covers suites without a row, and runner speed
      can still push a run past 700 s. Correct the numbers already given to the driver, and task 2.3's file.
2. **design.md D7: compare 17 legs with 14, and say that the basis of the owner's choice changed.** D7 concludes only that
   "17 is not clearly slower than 15 or 16". The escalation that led to 17 (`events.jsonl`, `escalation.raised`) told the
   owner 14 legs 1508 s and 17 legs 1494 s, so 17 looked slightly faster. The re-run gives 1492 and 1586: 17 is 94 s
   slower. `sim-5-backend.txt` also has the replay of real traffic, which D7 leaves out: mean 3428 s at 14 and 3980 s at
   17, with 15 runs slower and 4 faster. The 17-leg commit may stay as the owner's decision; report these figures in D7 and
   to the driver as a changed premise, next to the benefit (fewer legs near 25 minutes).
3. **D5, tasks 3.x and 5.1, e2e delta: dropping commit 2 would lose the spec for code in commit 1.** The "leg count has one
   source" rule and its scenario are implemented by commit 1 (D4, task 3.2) but sit in the headroom requirement that D5
   puts in commit 2. Put that requirement in commit 1's delta with 14 legs plus the one-source text and scenario; commit 2
   then changes only the number, the ruling and the delivery note. Also, D5 lists commit 2's content without the README, yet
   says "After the second, weights from 14-leg runs need `--legs 14`; README says so": word the README without a number in
   commit 1, or add it to commit 2's list.
4. **backend-ci-test-execution delta, scenario "the heaviest leg has headroom".** It requires a budget "stated in the
   change's design" and a real CI run. The design states no budget, and unlike the e2e delta this one does not say the CI
   run is pending. State the budget (for example predicted slowest-runner step against the 840 s limit) and add the
   pending-measurement note.

### Non-blocking notes
- D4: `DEFAULT_E2E_LEGS` is an exported constant today, and `run` imports the same module. Say in task 3.2 that it becomes
  a function (or lazy), otherwise an import-time read contradicts "read when the value is needed".
- D4: `ci.yml` line 1060 ("14 by default since HEL-2093") and the leg history in MISTAKES.md line 211 belong on task 3.4's list.
- `premise-validation.md` says eight specs have no row; the design's six is right for the current table.
- AC5 is covered by task 3.5 only; the proposal does not mention it.
