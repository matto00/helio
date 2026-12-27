# HEL-2263: Rebalance the CI test groups: 17 e2e legs, fresh backend and e2e weights

## Description

Priority Medium; label Follow-up; related to HEL-2152; no parent. (From Linear, 2026-12-25; issue tags shortened.)

HEL-2152 regenerated the e2e shard weights, but weights alone don't keep every leg under 20 minutes. An e2e leg that passes the 25-minute job limit fails `ci-complete` and blocks the merge.

Measured in HEL-2152 (`profile.md` in PR #1581):
* Runner speed is the larger cause: the same spec takes 1.44 times longer on an EPYC 7763 than on a Xeon 6975P-C.
* In the 13 newest first-attempt-green main runs, all 36 legs on a 7763 took over 20 minutes.
* 6 of the 28 main runs in that window had a leg cancelled at 25 minutes.
* The new weights cut the heaviest leg's extra work over the mean from about 11% to between 1% and 5%.

Projected job time for a leg on a 7763, with an even split: 14 legs 1357 s expected / 1484 s slowest; 17: 1158 / 1264; 18: 1106 / 1206; 19: 1060 / 1155; 20: 1018 / 1109. Splitting the slowest spec does not help: it is only 20% of a mean leg.

Done when:
* The owner has chosen a leg count (more legs cost more CI minutes) or decided to keep 14.
* If it changes, the CI workflow and the e2e-ci-sharding spec are updated together, and at least 5 main runs are profiled with the new weights.

Comment (2026-12-25): Owner decision: use 20 legs (REPLACED, see below). The lane should check the account's limit on concurrent GitHub Actions jobs first, because 20 e2e legs plus the other CI jobs may queue behind each other.
Comment (2026-12-25, later): Owner decision: use 17 legs. This replaces 20, because GitHub runs at most 20 of the account's jobs at once.

Comment on the ticket (Matt, Dec 26), part of the scope: also spread the backend tests over the existing five CI groups using fresh timings. Target: the slowest group's test step stays under 700 seconds. It took 534, 603, 666, 692 and 661 seconds in the last five runs on main, and CI stops a group at 840. For the browser tests: hel2274-connector-address takes about 100 seconds in CI, while the planner assumed 52.

## Acceptance criteria (as scoped for this run)

- OWNER (2026-12-25): 17 e2e legs. OWNER (2026-12-26): rebalance the backend tests over the existing five groups with
  fresh timings; target 700 s for the slowest group's test step over five main runs.
- No push, no pull request and no CI run until the driver gives a slot; stop after the evaluator's review.
- OWNER (2026-12-27, relayed by the driver): six backend groups, and keep 17 e2e legs. This replaces "five groups".
- AC1: backend weights regenerated from finished main runs; the split over six groups is even in measured seconds.
- AC2: every e2e spec the `dev` project discovers has a measured weight; a spec without a row gets a cautious default.
- AC3: 17 e2e legs and six backend legs, with the workflow and both specs updated together.
- AC4: the leg count is easy to change: one place where the code allows it, and a check that fails where it does not.
- AC5: the record of HEL-2152 is extended with the main runs that used its weights.
- Not reachable in this pull request, reported as MINOR: "at least 5 main runs are profiled" after the change.
- No product code, no spec bodies, no change to the 25-minute limit or the 840 s limit.
