## Why

The e2e database guard (`e2e/support/db.cjs`, HEL-2049) and its live probe (`e2e/support/dbGuardProbe.mjs`, HEL-2129)
have self-tests that no CI job or hook runs, so a change that weakens either can pass CI. Their database-backed cases
also skip silently when no database or backend is available, so wiring them into CI as they are would go green while
proving nothing. Separately, the probe defaults `BACKEND_PORT` to `10388`, a stale lane port, so a manual run can
register a user on whatever backend happens to listen there.

## What Changes

- A strict mode for both self-tests (`E2E_DB_GUARD_SELFTEST_STRICT=1`): any case that would be skipped fails the run
  instead, naming what was missing.
- `dbGuard.selftest.mjs`'s summary gains a skipped count; the probe's own `db.cjs` writes use `DB_USER` when set
  (CI's role) instead of always `$USER`.
- The CI runner script independently fails on any skip line or a missing self-test summary, so a skip path that
  forgets strict mode cannot go green.
- `dbGuardProbe.mjs` refuses to run without an explicit `BACKEND_PORT`, naming the variable, before it touches any
  database. No default port remains. `dbGuardProbe.selftest.mjs` gains a case proving the refusal.
- A CI runner script (`scripts/ci-e2e-db-guard-selftest.sh`) creates a throwaway "other" database, runs
  `npm run check:e2e-db-guard:selftest` in strict mode against the job's backend and database, and drops the
  throwaway database on every exit path.
- One new step in the `e2e-prod-build` job of `.github/workflows/ci.yml` (the only short CI job with both a Postgres
  service and a running backend) runs that script on every PR, before the production build.
- `e2e/README.md` documents the explicit port, strict mode and the CI step.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `e2e-seed-database-guard`: the guard and probe self-tests run in CI with every database-backed case executed (a
  skip fails), and the probe requires an explicit backend port.

## Impact

- `e2e/support/dbGuard.selftest.mjs`, `e2e/support/dbGuardProbe.mjs`, `e2e/support/dbGuardProbe.selftest.mjs`,
  `e2e/README.md`, new `scripts/ci-e2e-db-guard-selftest.sh`, `.github/workflows/ci.yml` (one step in
  `e2e-prod-build`).
- CI: adds the self-test runtime (seconds) to the `e2e-prod-build` job; measured and stated in the PR.
- No product code, schema or migration change.
