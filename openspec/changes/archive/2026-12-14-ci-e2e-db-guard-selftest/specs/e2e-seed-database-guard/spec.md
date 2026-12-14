## ADDED Requirements

### Requirement: CI runs the guard and probe self-tests with every case executed

CI SHALL run `npm run check:e2e-db-guard:selftest` on every pull request, in a job that has a Postgres database and a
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
