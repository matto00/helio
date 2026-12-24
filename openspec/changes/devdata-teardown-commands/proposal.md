## Why

After the next `concertino sync`, a delivery run records the dev database rows it creates and must delete them at
teardown through commands the project supplies (`devData`). Helio supplies none, so the teardown of any run that
recorded a row fails and its worktree is kept.

## What Changes

- `concertino.config.json` gets a `devData` block: `delete`, `exists` and `timeoutSec`. `probe` is left out (design D8).
- A new tracked script, `scripts/dev-data.cjs`, answers `exists` and performs `delete` for one exact row of the kinds
  `user`, `dashboard`, `pipeline` and `data-source`.
- A selftest runs the script against a throwaway Postgres cluster migrated from the repo's own migrations, in the CI
  `frontend` job.
- `docs/dev-data-teardown.md` says how to record a row; `CLAUDE.md` gets a line that points to it.

## Capabilities

### New Capabilities

- `dev-data-teardown`: how one recorded dev database row is looked up and deleted, and what is refused.

### Modified Capabilities

None.

## Impact

Tooling only: no product code, migration, API or dependency. The installed concertino ignores the new key until the
next sync.

## Non-goals

- Rows left by past runs.
- Uploaded files, database roles and whole databases. A lane drops its own database itself.
