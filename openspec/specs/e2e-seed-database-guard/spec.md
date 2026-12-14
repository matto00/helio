# e2e-seed-database-guard Specification

## Purpose
Keeps e2e seeding, querying and cleanup on the same database as the backend under test, so a test never writes to or
reads from a database the backend does not use, and never discloses connection credentials while refusing.

## Requirements

### Requirement: The e2e database connection comes only from the test process environment

The e2e database helpers SHALL resolve their connection URL from `E2E_DATABASE_URL` when set, otherwise from
`DATABASE_URL`, and their credentials from `DB_USER`/`DB_PASSWORD`, all read from the test process environment only.
They SHALL NOT read any database value from `backend/.env` or any other file. When no URL is set, every helper call
SHALL fail with a message that tells the reader to export the URL the backend under test was started with, before any
database process is spawned.

#### Scenario: URL unset

- **WHEN** neither `E2E_DATABASE_URL` nor `DATABASE_URL` is set in the test process and a seed or query helper is called
- **THEN** it throws before spawning `psql`, and nothing is read from or written to any database

#### Scenario: backend/.env present but ignored

- **WHEN** the worktree's `backend/.env` names a database and the test process exports no URL
- **THEN** the helper still refuses; it does not connect to the database named in the file

#### Scenario: Explicit override wins

- **WHEN** both `E2E_DATABASE_URL` and `DATABASE_URL` are set
- **THEN** the helper connects to `E2E_DATABASE_URL`

### Requirement: Test-scoped database calls are anchored to a backend-registered user

Every e2e database call made on behalf of a test SHALL name a user the backend under test registered, and SHALL
verify, in the same database session and before the caller's SQL runs, that this user exists in the connected
database. When it does not exist, the call SHALL fail loudly and the caller's SQL SHALL NOT execute, so nothing is
written and no query result is returned. A call that is not test-scoped (the run teardown, maintenance scripts,
selftests) SHALL declare that explicitly rather than skip the anchor silently.

#### Scenario: URL points at a different database from the backend's

- **WHEN** the URL is set to a database other than the one the backend under test uses, and a seed is called with a
  user the backend registered
- **THEN** the call throws, the target database's row counts are unchanged, and the caller's SQL never ran

#### Scenario: URL matches the backend's database

- **WHEN** the URL names the backend under test's database and the seed is called with a user the backend registered
- **THEN** the seed writes its rows and returns as before

### Requirement: Refusals never disclose connection details

No refusal or failure message from the e2e database helpers SHALL contain the connection URL, the database user, the
password, or the host. A message MAY name the environment variables to set.

#### Scenario: Refusal text is scrubbed

- **WHEN** the helper refuses because of a missing URL or a missing anchor user, with a URL that carries a user,
  password and host
- **THEN** the thrown message contains none of those values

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
