## ADDED Requirements

### Requirement: The backend leg count agrees across the workflow
The number of backend test legs SHALL be set by the backend job's matrix list. The shard count passed to the build SHALL
be derived from the matrix size, and a CI check SHALL fail, naming both values, when the leg that carries the
hang-diagnostics selftest is not the last leg or when the job's `max-parallel` differs from the number of legs. The leg
count is an owner decision recorded with the change that sets it (five legs since the owner decision of 2026-12-25).

#### Scenario: a leg is added and a dependent value is not updated
- **WHEN** the backend matrix list is extended and the last-leg condition or `max-parallel` keeps its old value
- **THEN** the CI check fails and its message names the stale value and the value the matrix implies

#### Scenario: every leg runs
- **WHEN** the backend job runs with five legs
- **THEN** all five may run at the same time, and each discovered suite runs on exactly one of them
