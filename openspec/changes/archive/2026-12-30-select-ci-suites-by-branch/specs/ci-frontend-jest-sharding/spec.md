## MODIFIED Requirements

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
