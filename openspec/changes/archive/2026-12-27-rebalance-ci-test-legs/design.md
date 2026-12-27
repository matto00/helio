## Context

See proposal.md for why. Both planners are longest-processing-time-first packers over a checked-in table:
`backend/project/TestShards.scala` and `scripts/e2e-shard/partition.mjs`. All timings below come from finished runs;
raw output and scripts are in `.concertino/runs/HEL-2263/evidence/` of the main checkout.

**Backend, measured.** The table comes from 11 main runs, listed in D1. Splits are judged on 30 pull request runs that built
no table. With five groups, the slowest test step passed 700 s in 2 of the 11 main runs (749 and 706 s, both since
HEL-2257 landed) and in 3 of the 30 pull request runs (max 790 s). `backend-judge-six.txt` replays all 41 runs:

| Tree, new table | Groups | Heaviest over mean | Slowest step, median / max | Runs over 700 s |
| --------------- | ------ | ------------------ | -------------------------- | --------------- |
| main 8c5e5b1c2 | 5 | 1.010 | 684 / 825 | 15 of 41 |
| main 8c5e5b1c2 | 6 | 1.010 | 575 / 698 | 0 of 41 |
| open branches landed, no rows for their suites | 5 | 1.013 | 722 / 875 | 27 of 41 |
| open branches landed, no rows for their suites | 6 | 1.035 | 598 / 737 | 1 of 41 |

A replay takes each real step and scales it by the judged seconds of the new group over those of the suites that group really
ran, with 30 s of sbt start kept fixed. It assumes the same mix of runner speeds; a maximum rests on one run. "Open branches"
are HEL-2271, 2272, 542, 2288, 2281 and 2283: 42 new suites, about 265 s, plus 17 s of growth. HEL-2288, 2281 and 2283 have no
CI run, so their local times count at 1.46 times, the ratio HEL-2271's suites show between CI and this desktop. HEL-2283 is
unfinished.

**Headroom budget (backend spec).** The heaviest group is at most 5% over the mean in judged seconds, and the replayed
slowest step stays under the 840 s limit. The legs compile nothing. Six groups meet it on main (1.0%, 698 s) and with the open
branches landed (3.5%, 737 s). Five groups do not (875 s). The check runs again right before the push.

**e2e.** Main has 347 specs; nine have no row in its table. Six were there when this change started. They measure 44, 71, 45, 74, 85 and 67 s; the planner used 52.

## Goals / Non-Goals

**Goals:** even groups in measured seconds, a safe guess for new tests, one place to change the leg count.
**Non-Goals:** a guarantee of 700 s in every run, faster tests, using fewer runners.

## Decisions

**D1: backend weights from 11 main runs** (51866728757 51872088642 51899300766 51907297012 52001111270 52009742991 52016547302
52023564505 52077697853 52096747191 52137452251), with the documented command (`extract-fresh-junit.py`, then
`gen-test-suite-weights.py --setup`). All ran the five-group layout and had five green groups on attempt 1.
Rejected: adding HEL-2267's five older runs (judged on the first eight runs: heaviest 1.015 over the mean, against 1.005), and correcting for runner
speed inside the generator: runner speed and group are not separable while every run uses one layout. No rows for open pull requests:
the table is regenerated once more right before the change is pushed.

**D2: e2e weights from 57 runs**: the 44 of HEL-2152 plus the 13 clean main runs since (51721806017 51729167983
51739010059 51750891981 51866728757 51872088642 51899300766 52009742991 52016547302 52023564505 52077697853 52096747191 52137452251).
"Clean" means every leg green on attempt 1 with 14 reports. The one exception is 52137452251, the newest main run: leg 13 is
green on attempt 2, and the report used is that attempt's. In a hold-out test (table without the newest three runs, judged on those three) the long
window gave a heaviest leg of 1675 s, the last 21 runs 1676, the last seven 1690. So keep the long window.

**D3: the default for a missing row is the 75th percentile (nearest rank) of the known rows**, in both planners: about
94 s for a spec (median 55) and about 3.3 s for a backend suite (median 1.5). Both use the same rank rule: ascending
values, index `ceil(0.75 x n) - 1`. The e2e planner keeps taking only rows of discovered files. An empty table gives 0
in the e2e planner and 1.0 in the backend planner, as today. New tests are heavier than the median: the six specs average 64 s, and
the 73 suites that were in open pull requests on 2026-12-26 average 6.7 s. A guess that is too high leaves a group with slack; one
that is too low is what stops a group at its limit. Rejected: the mean, since a few very heavy files move it; and
failing on a missing row, which would force a table change into each test pull request.

**D4: the leg count has one source, the e2e `strategy` block in `ci.yml`.** The constants `DEFAULT_E2E_LEGS` and
`EXPECTED_SHARD_REPORTS` become one function, `defaultE2eLegs()`: the length of `jobs.e2e.strategy.matrix.shard`, read with `js-yaml` (already a root dev dependency, used by the selftest). The file is
read when the value is needed for `plan` or `weights`; `run` gets the count as an argument and keeps doing so. A missing or
empty list throws and names the file. `max-parallel` stays next to the list, and the selftest fails when they differ.
Prose that repeats the count (e2e/README.md, `playwright.config.ts`, MISTAKES.md, other `ci.yml` comments) points to that
block instead. The owner-ruling history stays in the block's comment and in the spec. For the backend, the count already
follows the matrix, and `check-ci-backend-selftest-leg.mjs` guards the two literals that cannot.

**D5: commits.** The first three commits were made while the layout was open: tooling with 14 legs, 17 legs alone, the first
report. The owner has settled the layout, so the rest follows in one commit after the merge of main. Weights from 14-leg runs
need `--legs 14`; the README says, without a number, that runs from before the current count need `--legs <n>`.

**D6: exactly-once stays checked before any test runs**, in both planners. Neither check changes.

**D7: total long jobs.** 17 e2e + 6 backend = 23 against the account's limit of 20, so some wait for a runner. The simulation
was run with five backend groups (23 green runs) and not again with six: one run alone reaches `ci-complete` in 1492 s at 14 legs, 1519 at 15, 1563 at 16,
1586 at 17 and 1569 at 18 (medians). **The basis of the owner's choice changed:** the question that led to 17 gave 1508 s
for 14 legs and 1494 s for 17; now 17 is 94 s slower than 14. A replay of the real traffic since 2026-12-25 agrees: mean
3428 s at 14 legs and 3980 s at 17, median 1585 and 1602, with 15 runs slower and 4 faster. The benefit the simulation
does not count: shorter legs reach the 25-minute limit less often. OWNER, 2026-12-27, after seeing the cost: keep 17.

**D8: six backend groups. OWNER, 2026-12-27** ("Six groups"), on the figures above; relayed by the driver, like D7's. The matrix
list in `ci.yml` stays the one place that sets the count. Two literals must follow it, `max-parallel` next to it and the
last-leg condition of the diagnostics selftest, and `check-ci-backend-selftest-leg.mjs` already fails when either does not. Its
selftest now takes the numbers from the workflow instead of repeating them. Prose that repeats the count (MISTAKES.md, `ci.yml`
comments) points to the matrix. The 840 s limit and two forks per leg are unchanged.

## Risks / Trade-offs

- 700 s can still be passed on a slow runner -> 1 of 41 replayed runs, 737 s, about 100 s under the limit.
- No CI run has proved the change yet -> the proof is the planners' own output on finished runs; CI runs once the driver
  gives a slot.
- Tables age as the open branches land -> regenerate right before the push; the cautious default covers the gap.
- Reading `ci.yml` from the shard script couples two files -> they were already coupled by a selftest.

## Migration Plan

Merge, then read five main runs. Rollback is a revert.

## Gate-Chain Implications Checklist

`.husky/pre-commit` runs `check:e2e-shard:selftest`, which imports the changed modules.
**What does it execute?** Node only: the shard modules, plus the script's own argument checks as child processes.
**What environment does it inherit, and from where?** The hook's; it reads no variable of its own.
**Does it write anything outside its own sandbox?** Only a temp directory under the OS temp path, which it removes.
**Does it behave differently from a linked worktree than from a main checkout?** No. Paths resolve from the file's own
location, and it runs no git command.
**What happens on its first run?** It passes on the committed tree, and fails if `max-parallel` and the list disagree.

## Planner Notes

- The spec asks for five CI runs of a leg-count change. None is started before the driver gives a slot; the delivery note
  says the measurement is pending.
- The backend planner has no unit test harness. Its rule is checked through sbt's `eval`, with the output kept.
