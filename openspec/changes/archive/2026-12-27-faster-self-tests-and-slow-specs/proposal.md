## Why

The test audit (HEL-2297) found about 14 runner minutes per CI run, and up to 10 minutes per report-only commit, that
check nothing new: whole self-tests run three times, a timer nobody cancels, repeated measurements, serial waits, and
tests of migrations that production finished long ago.

## What Changes

- The credential-leak self-test checks its skip handling without re-running every case.
- `scripts/dev-data/psql.cjs` cancels its 90 s timer when psql can't start.
- The sbt hang self-test moves to `backend-compile`: always on main, on a PR only when its files change.
- Slow backend specs do the same checks with fewer repeats, or with their waits side by side.
- `DatabaseConnectionTimeoutSpec` checks the pools built from the real `application.conf`.
- Test classes for finished migrations go, after their live checks move to specs that run at the current schema.
- The commit hook skips code checks when a commit holds only report files under `openspec/changes/`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `precommit-ci-parity-guard`: the hook's report-only path, and the guard over it.
- `backend-ci-test-execution`: where and when the hang-diagnostics self-test runs.
- `agent-surface-credential-gate`: the self-test runs each case once; skip handling is proven separately.
- `dev-data-teardown`: a command that can't start psql ends at once.

## Impact

`.husky/pre-commit`, `.github/workflows/ci.yml`, `scripts/`, `backend/src/test`. No product code, API, schema or
migration change. Saving: about 14 runner minutes per CI run.

## Non-goals

A ready-made database per class, cheaper password hashing, jest compile changes and Spark (separate tickets). Weight
tables are regenerated only if the shard headroom check asks for it.
