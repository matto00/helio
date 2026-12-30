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

### Requirement: CI runs the guard and probe self-tests with every case executed

CI SHALL run `npm run check:e2e-db-guard:selftest` in every nightly run and on every pull request that runs the whole browser suite
or changes the guard, its probe or their self-tests, in a job that has a Postgres database and a
running backend, with `E2E_DB_GUARD_SELFTEST_STRICT=1`. In strict mode each self-test SHALL fail, naming what was
missing, instead of skipping any case; the probe self-test SHALL run against a throwaway "other" database that the CI
step creates before the run and drops after it, on success and on failure.

#### Scenario: Strict mode turns a skip into a failure

- **WHEN** a self-test runs with `E2E_DB_GUARD_SELFTEST_STRICT=1` and a case cannot run (no database URL, no probe
  databases, no `BACKEND_PORT`, no backend answering, or an empty `users` table)
- **THEN** the self-test exits non-zero and names the missing input

#### Scenario: The CI step fails on a skip that strict mode missed

- **WHEN** a self-test run by the CI step prints a skip line or omits its summary line, even while exiting zero
- **THEN** the CI step fails, naming the line or the missing summary

#### Scenario: A weakened guard fails the CI step

- **WHEN** `e2e/support/db.cjs` is changed to fall back to `backend/.env` for its database URL
- **THEN** the CI step running `check:e2e-db-guard:selftest` fails

#### Scenario: A probe that leaks a table fails the CI step

- **WHEN** `e2e/support/dbGuardProbe.mjs` is changed so that it no longer drops a table it created
- **THEN** the CI step running `check:e2e-db-guard:selftest` fails

#### Scenario: The throwaway database is removed

- **WHEN** the CI step finishes, whether the self-tests passed or failed
- **THEN** the throwaway database it created no longer exists

### Requirement: The live guard probe requires an explicit backend port

`e2e/support/dbGuardProbe.mjs` SHALL refuse to run when `BACKEND_PORT` is unset or empty, exiting non-zero with a
message naming `BACKEND_PORT`, before it creates any table or contacts any backend. It SHALL have no default port.

#### Scenario: No port, no run

- **WHEN** the probe is run without `BACKEND_PORT` in its environment
- **THEN** it exits non-zero, its message names `BACKEND_PORT`, and neither database's public tables change
