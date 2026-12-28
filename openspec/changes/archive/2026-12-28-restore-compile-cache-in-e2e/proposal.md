## Why

Every browser test group in CI compiles all 1,119 main source files itself, although `main` already saves a compile cache
(`backend-compile-v3-*`, 409 MB). In 15 finished runs the 17 or 18 groups waited 13.0 to 23.9 runner minutes per run for
their own compile. With the rule below, 94 finished
runs would have saved 6.7 (pull requests) and 7.2 (main) runner minutes on average, and the replayed whole runs end 19 s earlier
on average (evidence/wall.txt).

## What Changes

- Each browser group (the `e2e` legs, `e2e-prod-build`, `e2e-slow`) restores the newest compile cache that `main` wrote, before it
  starts the backend, and sbt compiles only what differs.
- A group skips the restore when the change is wide (more than 15 changed files under `backend/src/main`, or a changed build
  definition), because then the compile is as slow as a full one and the restore only costs time. It then works as today.
- A restored cache that is missing or incomplete is thrown away with a clear line in the log and the group compiles everything.
- The log of every group says how many main source files it compiled.
- No new cache entry is written. No permission, group count, test or product code changes.

## Capabilities

### New Capabilities
- `e2e-backend-compile-cache`: when a browser test group restores the compile cache of `main`, and what makes it safe.

### Modified Capabilities

None. `ci-actions-cache-budget` already says that every other job restores this cache without saving it; that stays true.

## Impact

`.github/actions/e2e-setup/action.yml`, the checkouts in `.github/workflows/ci.yml` (`e2e`, `e2e-prod-build`) and
`.github/workflows/e2e-slow.yml`, `scripts/e2e-backend.sh` (one log line), a new script with its self-test, `package.json`, docs.

## Non-goals

Turning off setup-sbt's own disk cache (about 3 more minutes, not proven safe here), a smaller main-only cache entry, and the
other setup time of the groups (HEL-1368, parked).
