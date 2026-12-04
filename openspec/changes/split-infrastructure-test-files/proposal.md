## Why

CONTRIBUTING.md caps a source file at ~400 lines. Thirteen Scala files under `backend/src/test` in the
`infrastructure` package are over it (8,744 lines, identical at a6aaa3a54 and at the base 0af9138a6). This is
sub-wave 4b (HEL-1973). Sub-wave 4a (HEL-1972) established and passed the proof method this change reuses.

## What Changes

- Split each of the thirteen files into cohesive files at or under ~400 lines, by behaviour group:
  `RlsOwnerTablesSpec` (1,084), `V94OutputsMigrationSpec` (1,069), `DataSourceRepositorySpec` (897),
  `PipelineStepRepositorySpliceSpec` (799), `DataSourceReferenceGuardNonSuperuserSpec` (740),
  `PipelineRunRepositorySpec` (736), `ConnectorRepositorySpec` (605), `V100ZeroRootGuardNonSuperuserSpec` (564),
  `FlywayNonSuperuserMigrationSpec` (499), `V98PipelineRootsMigrationSpec` (467), `RlsPrivilegedDmlSpec` (463),
  `AlertEventRepositorySpec` (411), `RlsSharingAwareTablesSpec` (410).
- Per-class DB lifecycle (EmbeddedPostgres start, roles, Flyway target, seed) that two or more new classes need moves
  into one support trait/object, not copied; every new class still owns its own database for its own lifetime.
- `FlywayNonSuperuserMigrationSpec` is a single test with a ~405-line body (`:92-497`): its body is cut into named helper steps in a support
  object, called in the original order from the same one test (the only place a test body is restructured).
- `backend/project/test-suite-weights.tsv`: remove replaced suite names, add the new ones, with values from the PR's
  own CI timings.
- Structure only: assertions, fixture values, timeouts and full test names (`<subject> should <title>`) do not change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a test-code refactor with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour, flake or production-code change. A defect found while splitting becomes a follow-up triage
  escalation.
- Test files in other packages (sub-waves 4c-4f).
- `.sql`/`.json` data fixtures under `backend/src/test/resources`.

## Impact

Test sources in `com.helio.infrastructure.persistence{,.alerts,.sources,.pipelines}`. More classes that each start
EmbeddedPostgres (and, for the migration specs, re-run Flyway and reload the pg_dump fixture) add CI time; it is
measured and recorded, and the weights file keeps the shards balanced.
