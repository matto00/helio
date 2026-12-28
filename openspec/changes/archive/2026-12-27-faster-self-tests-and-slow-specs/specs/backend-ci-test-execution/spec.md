## ADDED Requirements

### Requirement: The hang-diagnostics self-test runs on main and when its files change
The sbt hang-diagnostics self-test SHALL run once per CI run, in a job that also runs when `main` reuses a pull request's
result, on every push to `main`. On a pull request it SHALL run when the pull request changes a file it covers, and also
when the list of changed files can't be read or is empty. A CI check SHALL fail when the step sits in a job that a reused
`main` run skips, or when its condition could skip it without an explicit "not needed" answer.

#### Scenario: A push to main
- **WHEN** CI runs for a push to `main`, reused or not
- **THEN** the self-test runs

#### Scenario: A pull request that leaves its files alone
- **WHEN** a pull request changes none of the covered files
- **THEN** the self-test is skipped and the log says why

#### Scenario: The list can't be read
- **WHEN** the changed files of a pull request can't be read
- **THEN** the self-test runs

## MODIFIED Requirements

### Requirement: The backend leg count agrees across the workflow
The number of backend test legs SHALL be set by the backend job's matrix list. The shard count passed to the build SHALL
be derived from the matrix size, and a CI check SHALL fail, naming both values, when the job's `max-parallel` differs from
the number of legs. The leg
count is an owner decision recorded with the change that sets it (six legs since the owner decision of 2026-12-27, up from five).

#### Scenario: a leg is added and a dependent value is not updated
- **WHEN** the backend matrix list is extended and `max-parallel` keeps its old value
- **THEN** the CI check fails and its message names the stale value and the value the matrix implies

#### Scenario: every leg runs
- **WHEN** the backend job runs with six legs
- **THEN** all six may run at the same time, and each discovered suite runs on exactly one of them
