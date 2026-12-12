## MODIFIED Requirements

### Requirement: e2e CI legs keep headroom under the job timeout
The e2e CI matrix SHALL have enough legs that, across 5 consecutive main-branch CI runs in which every e2e leg
succeeded, the slowest e2e leg's wall time (job `completedAt - startedAt` from the GitHub API) is at most 20 minutes.
The leg count is an owner decision recorded with the change that sets it (12 legs since the HEL-2087 owner ruling of
2026-12-11); the job `timeout-minutes` SHALL NOT be raised to meet this requirement. A change to the leg count SHALL
also be measured on at least 5 counting CI runs of that change (every e2e leg succeeded and every leg's test report
and runner record is present), reporting per run the slowest and mean leg wall time and, per leg, the CPU model from
that leg's runner record. Every such measurement (before and after) SHALL also report leg wall time grouped by CPU
model (legs, share of legs, mean and maximum leg wall time, and legs over 20 minutes per model), SHALL name the slowest
CPU model seen, and SHALL state when a measured set contains no leg on that model rather than present a projection for
it as measured.

> Delivery note (HEL-2087, 12 legs, 2026-12-11): the 20-minute line is NOT met on EPYC 7763 runners in this change's
> PR runs. Over 5 counting attempts (60 legs, all green) 3 of the 12 legs that ran on a 7763 took 1271 s, 1203 s and
> 1245 s (all leg 1); the other nine 7763 legs took 1009-1129 s, and every leg on the other classes seen (Xeon 6975P-C,
> 8573C, 6973P-C, EPYC 9V74, 9V45) was at most 1046 s. The Xeon 8370C was not seen. The 7763 mean fell from 1364 s
> to 1113 s and no leg failed or was cancelled. The owner accepted this on 2026-12-12; the post-merge main watch
> (5 consecutive all-green main runs) is the confirming measurement and is not claimed by this change.

#### Scenario: Headroom measured on main
- **WHEN** 5 consecutive all-green main runs complete after a change to the leg count
- **THEN** the slowest e2e leg in each of them is at most 20 minutes, reported as a before/after table with run ids

#### Scenario: Leg-count change measured on its own runs
- **WHEN** a change to the leg count is delivered
- **THEN** its evidence lists at least 5 counting CI runs of the change, each with run id, slowest and mean leg wall
  time, and every leg's CPU model from its runner record

#### Scenario: Leg times reported per CPU class
- **WHEN** a before or after set of a leg-count change is reported
- **THEN** it includes a table of leg wall time per CPU model, names the slowest CPU model seen, and, if the set has
  no leg on that model, says so instead of reporting a projected figure as measured

#### Scenario: A leg slower than 20 minutes
- **WHEN** any of those runs has an e2e leg slower than 20 minutes
- **THEN** the requirement is reported as not met with the measured table, naming the leg's CPU model and its leg factor
  against the run's other legs as the stated cause, and the leg count or per-leg cost is revisited rather than the
  timeout raised
