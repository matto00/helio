## MODIFIED Requirements

### Requirement: Backend shard packing weights reflect current suites
The per-suite weights used to pack backend test suites into CI shards SHALL be regenerated from measured CI suite
timings, cover every suite that exists in the tree at regeneration time, and be reproducible by a documented command,
so that no shard leg's predicted test time drifts toward its in-step deadline because new suites were packed at a
placeholder weight. A suite with no row SHALL be packed at the 75th percentile of the known rows.

#### Scenario: weights cover the current suites
- **WHEN** the weights are regenerated
- **THEN** every backend test suite discovered by the build has a measured weight, and the regeneration command and the
  CI runs it read are recorded

#### Scenario: the heaviest leg has headroom
- **WHEN** the shard partition is computed from the regenerated weights
- **THEN** the predicted test time of the heaviest leg plus its measured compile time is within the headroom budget
  stated in the change's design, and a real CI run of the change shows every leg finishing inside the in-step deadline

> Delivery note (HEL-2263, 2026-12-26): the CI run of this change is still to come.
> The predicted headroom comes from replaying finished runs.

#### Scenario: a suite without a row is weighed cautiously
- **WHEN** a discovered suite has no row in the weight table
- **THEN** it is packed at the 75th percentile of the known rows, on exactly one leg

### Requirement: The backend leg count agrees across the workflow
The number of backend test legs SHALL be set by the backend job's matrix list. The shard count passed to the build SHALL
be derived from the matrix size, and a CI check SHALL fail, naming both values, when the leg that carries the
hang-diagnostics selftest is not the last leg or when the job's `max-parallel` differs from the number of legs. The leg
count is an owner decision recorded with the change that sets it (six legs since the owner decision of 2026-12-27, up from five).

#### Scenario: a leg is added and a dependent value is not updated
- **WHEN** the backend matrix list is extended and the last-leg condition or `max-parallel` keeps its old value
- **THEN** the CI check fails and its message names the stale value and the value the matrix implies

#### Scenario: every leg runs
- **WHEN** the backend job runs with six legs
- **THEN** all six may run at the same time, and each discovered suite runs on exactly one of them
