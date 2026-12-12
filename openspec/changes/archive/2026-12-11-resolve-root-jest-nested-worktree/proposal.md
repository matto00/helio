## Why

`npm test` (HEL-2076's `scripts/run-jest-suites.cjs`) spawns root jest at `<repo>/node_modules/.bin/jest`. A delivery
worktree under `.claude/worktrees/` has no root `node_modules`, so after merging main its first `npm test` and every
pre-commit hook fails with `spawnSync .../node_modules/.bin/jest ENOENT`. Every lane that merges main hits it.

## What Changes

- The wrapper resolves root jest with Node module resolution starting at the repository root (the directory above
  the script, from `__dirname`), the same parent-directory walk npm's PATH gave the old `jest` command, and runs it
  with the current Node executable. No extra install step in a nested worktree.
- If jest resolves nowhere, the wrapper prints one message naming jest and exits non-zero without running a suite.
- A red-first test runs the real wrapper in a nested fixture layout (jest only in an ancestor `node_modules`) and
  fails on today's code with the ENOENT.
- `HELIO_JEST_SHARD` handling, the argument forms, the stop-on-first-failure and exit mapping, `check:jest-shards`
  (and its selftest), `check:precommit-ci-parity`, `check:ci-complete-needs` and the HEL-1442 caps are unchanged.

## Capabilities

### New Capabilities

### Modified Capabilities
- `ci-frontend-jest-sharding`: adds a requirement that `npm test` finds root jest by module resolution from the
  repository root, so it runs in a nested worktree with no root `node_modules`.

## Impact

- `scripts/run-jest-suites.cjs`, `scripts/run-jest-suites.test.js` (+ a new nested-layout test file if needed).
- No CI workflow, package.json script, hook or dependency change.

## Non-goals

- Changing the frontend suite's invocation (`npm --prefix frontend test`), the shard plan, or any CI job (HEL-2087 owns
  the e2e job).
- Making other hook steps independent of a parent `node_modules` (they already resolve through npm's PATH walk).
