# ci-frontend-jest-sharding Specification

## Purpose
Keeps the CI jest run (root and frontend suites) well inside its job timeout by running it as parallel shards, with a
proof that every suite runs in exactly one shard and with local `npm test` behaviour unchanged.

## Requirements

### Requirement: CI jest runs as parallel shards covering both suites
The CI workflow SHALL run `npm test` in a dedicated `frontend-jest` job, whenever the frontend suite is selected (see `ci-suite-selection`), as a matrix of N legs (N = 3), each leg
setting `HELIO_JEST_SHARD=<i>/<N>`, so that every leg runs shard `<i>` of the root jest suite and shard `<i>` of the
frontend jest suite. The `frontend` job SHALL NOT run `npm test`.
`frontend-jest` SHALL be listed in `ci-complete`'s `needs`, so a failing or cancelled leg fails `ci-complete`.

#### Scenario: A failing test in one shard fails the required check
- **WHEN** one test in any shard fails
- **THEN** that leg fails, the `frontend-jest` job result is `failure`, and `ci-complete` fails

#### Scenario: Parity and needs guards still pass
- **WHEN** `check:precommit-ci-parity` and `check:ci-complete-needs` run against the changed workflow
- **THEN** both pass, with the hook's `npm test` covered by the `frontend-jest` job

### Requirement: Every jest suite runs in exactly one shard
A check SHALL read the `frontend-jest` matrix and its `HELIO_JEST_SHARD` template from ci.yml and fail closed unless
the matrix is exactly `1..N` and the template's denominator is N. It SHALL then list, for each shard and for both the
root and the frontend jest configuration, the test files the `npm test` wrapper's own commands for
`HELIO_JEST_SHARD=<i>/<N>` would run (`--listTests --json`), and SHALL fail unless every wrapper command carries the
shard argument, the union equals the unsharded list and no file appears in two shards. A selftest SHALL prove the
check fails for a dropped file, a duplicated file, an extra file, an empty shard, a denominator mismatch, a
non-contiguous matrix, a missing matrix, and a wrapper command list missing the shard argument on one suite. Both
SHALL run in a job in `ci-complete`'s `needs`.

#### Scenario: Real partition is exact-once
- **WHEN** the check runs against the repository
- **THEN** it reports each suite's file count per shard and exits zero

#### Scenario: A dropped file is caught
- **WHEN** the check's comparison is fed shard lists missing one file of the full list
- **THEN** it fails naming that file

#### Scenario: A duplicated file is caught
- **WHEN** the check's comparison is fed shard lists in which one file appears in two shards
- **THEN** it fails naming that file and both shards

### Requirement: Local npm test is unchanged
With `HELIO_JEST_SHARD` unset, `npm test` SHALL run the root jest suite and then the frontend jest suite with exactly
the arguments it ran before this change (root `jest` with no arguments; extra arguments are passed to the inner
`npm --prefix frontend test` command only, where they are npm flags and never reach jest), stop after a
failing root suite, and exit with the failing suite's status (a signal-killed suite exits non-zero). The HEL-1442
local caps SHALL be unchanged. A set but malformed `HELIO_JEST_SHARD` (not `<i>/<n>` with 1 <= i <= n), or a set
`HELIO_JEST_SHARD` together with extra arguments, SHALL fail before any test runs, naming the variable.

#### Scenario: Unset variable
- **WHEN** `npm test` runs with `HELIO_JEST_SHARD` unset
- **THEN** the commands run are `jest` (root) and then `npm --prefix frontend test` with any extra arguments, with no
  `--shard` argument

#### Scenario: Malformed variable
- **WHEN** `HELIO_JEST_SHARD=4/3` or `HELIO_JEST_SHARD=x`
- **THEN** `npm test` exits non-zero before running jest with a message naming `HELIO_JEST_SHARD`

### Requirement: Each CI job keeps at least 25% headroom
The `frontend` job's and each `frontend-jest` leg's measured duration on the delivering PR's CI SHALL be at most 75%
of its `timeout-minutes`, and the slowest recent pre-change `frontend` time (1176 s) SHALL be stated with the
post-change times in the delivery evidence.

#### Scenario: PR CI times recorded
- **WHEN** the delivering PR's CI completes
- **THEN** the recorded duration of `frontend` and of every `frontend-jest` leg is at most 0.75 x its timeout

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
