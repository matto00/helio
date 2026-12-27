## MODIFIED Requirements

### Requirement: The apt archive cache is written from main by one job
The e2e apt archive cache SHALL be saved only by a workflow run for a push to `refs/heads/main`, only by the one job
that is designated to save the e2e `node_modules` cache in that run (`e2e` leg 1, or `main-caches` when the run reuses a
pull-request result), and only when that job had to download at least one archive
that the restored cache did not hold. Every other job, and every pull-request, scheduled or tag run, SHALL only
restore it.

#### Scenario: pull-request run
- **WHEN** a pull-request run's e2e jobs complete
- **THEN** no apt archive cache entry scoped to `refs/pull/<N>/merge` is created

#### Scenario: main push with nothing new downloaded
- **WHEN** the designated job on a `main` push restores archives that cover every needed package
- **THEN** it saves no new apt archive cache entry
