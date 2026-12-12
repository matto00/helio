## ADDED Requirements

### Requirement: npm test finds root jest by module resolution from the repository root
`npm test` SHALL locate the root jest suite's jest by Node module resolution starting at the repository root (the
directory above the wrapper script, derived from the script's own location, never from the current working
directory), so it finds jest in the repository's own `node_modules` or, when that is absent, in the nearest ancestor
directory's `node_modules`, and SHALL run it with the Node executable running the wrapper. It SHALL need no install
step at the root of a nested worktree whose ancestor checkout has jest installed. When jest resolves nowhere, `npm
test` SHALL exit non-zero before running either suite, with one message naming jest. The arguments jest receives
(none unsharded, `--shard=<i>/<n>` sharded) and the frontend command SHALL be unchanged.

#### Scenario: Nested worktree with no root node_modules
- **WHEN** `npm test` runs in a checkout with no `node_modules` of its own, nested below a directory whose
  `node_modules` contains jest
- **THEN** the root suite runs with that jest (no `ENOENT`), and its exit status decides whether the frontend suite
  runs

#### Scenario: Jest resolves nowhere
- **WHEN** no `node_modules` from the repository root upward contains jest
- **THEN** `npm test` exits non-zero without running either suite and prints a message naming jest

#### Scenario: Shard arguments unchanged
- **WHEN** `HELIO_JEST_SHARD=2/3`
- **THEN** the resolved root jest receives exactly `--shard=2/3` and `check:jest-shards` still proves every suite runs
  in exactly one shard
