# HEL-2086: npm test fails in nested worktrees: run-jest-suites.cjs calls root jest by absolute path

## Description

HEL-2076 changed `npm test` to run `scripts/run-jest-suites.cjs`. That script runs jest from
`<repo>/node_modules/.bin/jest`, an absolute path built from `__dirname` (line 15).

Delivery lane worktrees live under `.claude/worktrees/` and have no root `node_modules` of their own. Before HEL-2076
they found jest through npm's walk up the parent directories, and the absolute path skips that walk. So once a lane
merges main, its first pre-commit run fails with `spawnSync .../node_modules/.bin/jest ENOENT`. Running `npm ci` at the
worktree root works around it.

HEL-2074's lane found this on 2026-12-11.

## Acceptance criteria

- [ ] `npm test` and the pre-commit hook work in a nested worktree that has no root `node_modules`, with no extra
  install step.
- [ ] Resolve jest the way npm does (for example `require.resolve('jest/bin/jest')` or the PATH npm sets up), keeping
  the "paths from `__dirname`, never cwd" property.
- [ ] Add a red-first test that reproduces the ENOENT.
- [ ] The HELIO_JEST_SHARD behaviour and the `check:jest-shards` exact-once proof stay unchanged.

## Driver brief (claims to verify, owner ruling 2026-12-11: High priority)

- Reproduce red FIRST in this worktree (no root node_modules), BEFORE any `npm ci` at the worktree root: `npm test`
  and the pre-commit hook; commit the red as .txt evidence. Never run `npm ci` at the worktree root.
- `check:jest-shards` + selftest, `check:precommit-ci-parity`, `check:ci-complete-needs` and the HEL-1442 local caps
  stay unchanged; CI still shards exactly once.
- Red-first automated test of the ENOENT case, failable by mutation.
- Concertino's test-gate-in-isolation.sh does not run `.cjs` targets (CON-289): run the wrapper directly and show
  its output; do not trust an empty isolation transcript.
- HEL-2087 (another lane) edits ci.yml's e2e job: do not touch the e2e job. Merge main before the final gate.
