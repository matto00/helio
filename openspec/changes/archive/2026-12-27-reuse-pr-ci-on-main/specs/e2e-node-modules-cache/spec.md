## MODIFIED Requirements

### Requirement: The node_modules cache is written from main by one job
The e2e `node_modules` cache SHALL be saved only by a workflow run for a push to `refs/heads/main`, only when that
run's restore missed, and only from exactly one job, immediately after installation: the ci.yml `e2e` leg 1, or the
`main-caches` job when the run reuses a pull-request result and `e2e` is skipped.
Every other job and every pull-request, scheduled or tag run SHALL only restore it.

#### Scenario: pull-request run
- **WHEN** a pull-request CI run completes
- **THEN** no `e2e-node-modules-*` cache entry scoped to `refs/pull/<N>/merge` exists for it

#### Scenario: main push with a new key
- **WHEN** a push to `main` produces a key with no existing entry
- **THEN** exactly one job of that run saves it, and a later run with the same lockfiles restores it
