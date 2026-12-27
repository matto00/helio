## Context

See proposal.md for why. Both planners are longest-processing-time-first packers over a checked-in table:
`backend/project/TestShards.scala` and `scripts/e2e-shard/partition.mjs`. All timings below come from finished runs;
raw output and scripts are in `.concertino/runs/HEL-2263/evidence/` of the main checkout.

**Backend, measured.** Table candidates come from eight main runs (51866728757 51872088642 51899300766 51907297012
52001111270 52009742991 52016547302 52023564505). They are judged on 27 pull request runs that built no table
(`backend-judge.txt`). The slowest test step passed 700 s in 0 of the 8 main runs (median 642, max 692) and in 2 of the 27
pull request runs (752 and 790 s). Both of those had 11 to 14 suites with no weight row.

| Groups, table | Group seconds (judged) | Heaviest over mean | Slowest step, median / max | Runs over 700 s |
| ------------- | ---------------------- | ------------------ | -------------------------- | --------------- |
| 5, today | 974 to 1047 | 1.026 | 659 / 790 | 2 of 35 (measured) |
| 5, regenerated | 1018 to 1026 | 1.005 | 652 / 784 | 2 of 35 (replayed) |
| 5, regenerated, open pull requests landed | 1113 to 1124 | 1.005 | 711 / 854 | 20 of 35 (replayed) |
| 6, regenerated, open pull requests landed | 926 to 939 | 1.008 | 595 / 716 | 1 of 35 (replayed) |

"Replayed" takes each real step and scales it by the judged seconds of the new group over those of the suites that group
really ran, with 30 s of sbt start kept fixed. It assumes the same mix of runner speeds; a maximum rests on one run.
"Open pull requests landed" covers HEL-2257, HEL-595, HEL-606, HEL-542, HEL-2271 and HEL-2272: 73 suites that add 490 s
(10%). HEL-2271's rows come from a second attempt (run 51988566645), so that run gives no step times.

What follows: today's groups are already nearly even, so a new table gains about 10 s. Five groups cannot hold 700 s once
those pull requests land, and one replayed run passes 840 s. The gain that matters is a fair weight for suites without a row.
An earlier version claimed a larger imbalance and 41% of runs over 700 s; that fit had not converged and is withdrawn.

**Headroom budget (backend spec).** The heaviest group is at most 5% over the mean in judged seconds, and the replayed
slowest step stays under the 840 s limit. The legs compile nothing. Regenerated on today's tree: 0.5% and 784 s, inside the
budget. With the open pull requests landed it is 854 s, outside it. So the regeneration right before the push reruns the
judge, and if the budget is missed the change is not pushed: it is reported and waits for the owner's choice of layout.

**e2e.** Main has 344 specs; six have no row. They measure 44, 71, 45, 74, 85 and 67 s; the planner used 52.

## Goals / Non-Goals

**Goals:** even groups in measured seconds, a safe guess for new tests, one place to change the leg count.
**Non-Goals:** a guarantee of 700 s, faster tests, a sixth backend group.

## Decisions

**D1: backend weights from the eight runs above**, with the documented command (`extract-fresh-junit.py`, then
`gen-test-suite-weights.py --setup`). All eight ran the five-group layout and had five green groups on attempt 1.
Rejected: adding HEL-2267's five older runs (heaviest 1.015 over the mean, against 1.005), and correcting for runner
speed inside the generator: runner speed and group are not separable while every run uses one layout. No rows for open pull requests:
the table is regenerated once more right before the change is pushed.

**D2: e2e weights from 54 runs**: the 44 of HEL-2152 plus the ten clean main runs since (51721806017 51729167983
51739010059 51750891981 51866728757 51872088642 51899300766 52009742991 52016547302 52023564505). "Clean" means green on
attempt 1 with 14 reports. In a hold-out test (table without the newest three runs, judged on those three) the long
window gave a heaviest leg of 1675 s, the last 21 runs 1676, the last seven 1690. So keep the long window.

**D3: the default for a missing row is the 75th percentile (nearest rank) of the known rows**, in both planners: about
94 s for a spec (median 55) and about 3.0 s for a backend suite (median 1.4). Both use the same rank rule: ascending
values, index `ceil(0.75 x n) - 1`. The e2e planner keeps taking only rows of discovered files. An empty table gives 0
in the e2e planner and 1.0 in the backend planner, as today. New tests are heavier than the median: the six specs average 64 s, and
the 73 suites in the open pull requests average 6.7 s. A guess that is too high leaves a group with slack; one
that is too low is what stops a group at its limit. Rejected: the mean, since a few very heavy files move it; and
failing on a missing row, which would force a table change into each test pull request.

**D4: the leg count has one source, the e2e `strategy` block in `ci.yml`.** The constants `DEFAULT_E2E_LEGS` and
`EXPECTED_SHARD_REPORTS` become one function, `defaultE2eLegs()`: the length of `jobs.e2e.strategy.matrix.shard`, read with `js-yaml` (already a root dev dependency, used by the selftest). The file is
read when the value is needed for `plan` or `weights`; `run` gets the count as an argument and keeps doing so. A missing or
empty list throws and names the file. `max-parallel` stays next to the list, and the selftest fails when they differ.
Prose that repeats the count (e2e/README.md, `playwright.config.ts`, MISTAKES.md, other `ci.yml` comments) points to that
block instead. The owner-ruling history stays in the block's comment and in the spec. For the backend, the count already
follows the matrix, and `check-ci-backend-selftest-leg.mjs` guards the two literals that cannot.

**D5: two commits, the leg count alone in the second**, so it can be dropped without touching the rest. The first
commit keeps 14 legs, is green, and holds the "headroom" requirement with the one-source rule and 14 legs. The second
changes only the `ci.yml` strategy block and its comment, the number, ruling and delivery note in that requirement, and
the evidence of the 17-leg plan. The README says, without a number, that runs from before the current count need `--legs <n>`.

**D6: exactly-once stays checked before any test runs**, in both planners. Neither check changes.

**D7: total long jobs.** 17 e2e + 5 backend = 22 against the account's limit of 20. The simulation was re-run with
five backend groups (23 green runs): one run alone reaches `ci-complete` in 1492 s at 14 legs, 1519 at 15, 1563 at 16,
1586 at 17 and 1569 at 18 (medians). **The basis of the owner's choice changed:** the question that led to 17 gave 1508 s
for 14 legs and 1494 s for 17; now 17 is 94 s slower than 14. A replay of the real traffic since 2026-12-25 agrees: mean
3428 s at 14 legs and 3980 s at 17, median 1585 and 1602, with 15 runs slower and 4 faster. The benefit the simulation
does not count: shorter legs reach the 25-minute limit less often. 17 stays the owner's decision, in its own commit, and
these figures go to the driver as a changed premise.

## Risks / Trade-offs

- 700 s does not hold in five groups once the open pull requests land -> reported with the figures for six groups.
- No CI run proves the change tonight -> the proof is the planners' own output on finished runs; the first CI run
  happens when the owner has settled the layout.
- Tables age as the six open pull requests land -> regenerate right before the push; the cautious default covers the gap.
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

- The spec asks for five CI runs of a leg-count change. None is started tonight, by the owner's wish; the delivery note
  says the measurement is pending.
- The backend planner has no unit test harness. Its rule is checked through sbt's `eval`, with the output kept.
