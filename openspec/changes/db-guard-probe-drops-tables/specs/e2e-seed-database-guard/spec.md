## ADDED Requirements

### Requirement: The live guard probe leaves both databases' tables as it found them

`e2e/support/dbGuardProbe.mjs` SHALL drop every table it created in the backend database and in the other database
before it exits, whether the run succeeds or fails, and SHALL NOT drop a table that existed before the run started.
`e2e/README.md` SHALL name the tables the probe creates in each database and state that it removes them.

#### Scenario: A successful run adds no table

- **WHEN** the probe runs to completion against a backend database and an other database
- **THEN** each database's set of public tables afterwards equals its set before the run

#### Scenario: A run that fails mid-probe adds no table

- **WHEN** the probe fails after creating its tables (for example the backend register call cannot connect)
- **THEN** the probe exits non-zero and each database's set of public tables afterwards equals its set before the run

#### Scenario: A pre-existing table survives

- **WHEN** the other database already has a `users` table before the probe runs
- **THEN** that `users` table still exists after the run, with its rows unchanged
