## MODIFIED Requirements

### Requirement: e2e shard assignment is weighted from CI evidence
Shard assignment SHALL be a deterministic function of the discovered spec files and a checked-in per-spec weight table
derived from CI Playwright reports (not local runs). Specs absent from the table SHALL receive a cautious default
weight: the 75th percentile of the rows for currently discovered specs, so that a new spec is more likely to leave its leg
with slack than to overload it, and SHALL be printed as defaulted. The table SHALL be regenerable from CI artifacts by a documented command. When the regeneration is given the
current discovered test list, each test result in a report SHALL be weighted to a current spec file by its title path
(the describe chain plus the test title, excluding the file-level suite and the project) as follows: to the
file the report names if that file still contains a test with the same title path; otherwise to the one current file
that contains a test with that title path (a test moved by a split); otherwise to the file the report names if that
file is still discovered (a renamed test). A result whose title path is in several current files, none of them the
reported one, SHALL make the regeneration fail and name the test. A result that matches no current test and whose
file is no longer discovered SHALL be left out of the table and named on the regeneration's diagnostic output.

#### Scenario: Assignment is deterministic
- **WHEN** two legs of the same run compute the assignment from the same discovered specs and weight table
- **THEN** they compute the identical partition

#### Scenario: A split spec is weighted from the runs that measured it before the split
- **WHEN** a spec file is split into several files and the table is regenerated, with the current test list, from CI
  reports taken before the split
- **THEN** each new file's weight is the median across runs of the summed duration of the tests it now contains, and the old
  file has no row

#### Scenario: An ambiguous moved test fails the regeneration
- **WHEN** a report test's file no longer contains its title path and that title path is in more than one current file
- **THEN** the regeneration fails and names the test, rather than guessing or double-counting its duration

#### Scenario: Regeneration without the test list is unchanged
- **WHEN** the table is regenerated without the current test list
- **THEN** each result is weighted to the file its report names, exactly as before this change

#### Scenario: A spec without a row is weighed cautiously
- **WHEN** a discovered spec has no row in the weight table
- **THEN** it is packed at the 75th percentile of the discovered specs' rows and the plan names it as defaulted

### Requirement: e2e CI legs keep headroom under the job timeout
The e2e CI matrix SHALL have enough legs that, across 5 consecutive main-branch CI runs in which every e2e leg
succeeded, the slowest e2e leg's wall time (job `completedAt - startedAt` from the GitHub API) is at most 20 minutes.
The leg count is an owner decision recorded with the change that sets it (17 legs since the HEL-2263 owner ruling of
2026-12-25, up from 14 under HEL-2093). It SHALL be set by the e2e job's matrix list in the CI workflow; the planning
command SHALL take its default from that list, and a check SHALL fail when `max-parallel` differs from the list's length; the job `timeout-minutes` SHALL NOT be raised to meet this requirement. A change to the leg count SHALL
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

> Delivery note (HEL-2093, 14 legs, 2026-12-12): the 20-minute line is NOT met on EPYC 7763 runners in this change's PR
> runs. Over 5 counting attempts (70 legs, all green) 1 of the 16 legs that ran on a 7763 took 1210 s (attempt 4, leg 1);
> the other fifteen took 953-1139 s, and every leg on the other classes seen (Xeon 6975P-C, 8573C, 6973P-C,
> EPYC 9V74, 9V45) was at most 1022 s. The 7763 mean is 1047 s (1132 s before, with 4 of 33 legs over 1200 s). The
> investigation of leg 1 found per-VM variance, not a fixable cause. The slow leg's leg factor was 1.38x (1210 s against
> that run's mean leg of 878 s, run 49080206775, a 7763 draw for leg 1). The requirement is not met; the owner accepted
> that on 2026-12-13 (accept-and-deliver). A later all-green run (49167704578, after the last merge of main, not a
> counting attempt) ran leg 5 on a 7763 at 1319 s (1.40x that run's mean leg of 940 s, 181 s under the 25-minute timeout)
> and the owner accepted that too (accept-and-deliver). The post-merge main watch is the confirming measurement and is not claimed by
> this change.

> Delivery note (HEL-2263, 17 legs, 2026-12-26): not measured yet. The owner asked for no CI runs that night, so both
> the five counting runs of this change and the five consecutive main runs after it are still to come.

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

#### Scenario: The leg count has one source
- **WHEN** the matrix list is changed and `max-parallel` keeps its old value
- **THEN** the check fails and names both values, and the planning command's default already follows the list
