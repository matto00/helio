## ADDED Requirements

### Requirement: A command that can't start psql ends at once
When `psql` can't be started, the script SHALL report it and exit without waiting for the query time limit. The time limit
SHALL still stop a query that runs too long.

#### Scenario: psql is not installed
- **WHEN** a command runs on a machine without `psql`
- **THEN** it exits non-zero within a few seconds

#### Scenario: A query never ends
- **WHEN** psql runs longer than the time limit
- **THEN** it is killed and the command exits non-zero
