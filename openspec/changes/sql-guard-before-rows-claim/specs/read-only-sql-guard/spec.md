## ADDED Requirements

### Requirement: The stored-query guard decides before any rows-pool claim

Every SQL read SHALL run the read-only query guard on the stored query before it creates a direct-read rows unit or
takes or waits for any rows-pool claim, including the group claim a pipeline run takes for all of its roots. A query the guard refuses SHALL be refused with the guard's own message, at
once, whatever the state of the rows pool, and SHALL take no claim. A query the guard accepts SHALL take its claim
exactly as before. The in-session re-check, which needs a live connection, SHALL still run after the claim and the
connection.

#### Scenario: Refused query under a full rows pool

- **WHEN** the rows pool is full and a SQL read is made for a query the guard refuses
- **THEN** the read fails with the guard's message, not the busy message, without waiting for the claim budget and without taking a claim

#### Scenario: Pipeline run with a refused SQL root under a full rows pool

- **WHEN** the rows pool is full and a pipeline run, dry run, step or Output preview, or Output backfill has a SQL root whose stored query the guard refuses
- **THEN** the run fails at once with the guard's message, the same failure it gives with an empty pool, without taking the run's group claim

#### Scenario: Refused query answers the same whatever the pool state

- **WHEN** the same guard-refused query is read once with an empty rows pool and once with a full one
- **THEN** both reads fail with the same message and the route answers the same status

#### Scenario: Accepted query under a full rows pool

- **WHEN** the rows pool is full and a SQL read is made for a query the guard accepts
- **THEN** the read waits for its claim and fails with the busy message exactly as before
