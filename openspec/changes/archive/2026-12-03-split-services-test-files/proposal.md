## Why

CONTRIBUTING.md caps a source file at ~400 lines. Fourteen Scala files under `backend/src/test` in
`services/{pipelines,proposals,alerts,auth}` are over it (10,069 lines, identical at a6aaa3a54 and at the base
db252ac8c). This is sub-wave 4c (HEL-1974). Sub-waves 4a (HEL-1972) and 4b (HEL-1973) established and passed the proof
method this change reuses.

## What Changes

- Split each of the fourteen files into cohesive files at or under ~400 lines, by behaviour group:
  `PipelineRunServiceSpec` (2,737), `DashboardAuthoringServiceSpec` (932), `PipelineCycleDetectionServiceSpec` (815),
  `PipelineCreateTransactionalSpec` (734), `PipelineRunServiceTerminalOrderingSpec` (642), `AuthoringTelemetrySpec`
  (535), `PipelineRunEditorPersistenceSpec` (528), `AutoRunTriggerServiceSpec` (496), `AlertEvaluationServiceSpec`
  (494), `FireTimeRunConfigGateSpec` (456), `PipelineScheduleServiceSpec` (441), `AuthServiceSpec` (441),
  `AlertRuleServiceSpec` (410), `PipelineRunGuardIntegrationSpec` (408).
- Per-class DB lifecycle (EmbeddedPostgres start, Flyway, contexts, repos, services, stubs) that two or more new
  classes need moves into one support trait/object, not copied; every new class still owns its own database for its
  own lifetime.
- No single test body is over ~70 lines, so (unlike 4b's `FlywayNonSuperuserMigrationSpec`) no test body is
  restructured; every test moves whole.
- `backend/project/test-suite-weights.tsv`: remove replaced suite names, add the new ones, with values from the PR's
  own CI timings plus max(1.0 s, measured per-class setup).
- Structure only: assertions, fixture values, timeouts and full test names (`<subject> should <title>`) do not change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a test-code refactor with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour, flake or production-code change. A defect found while splitting becomes a follow-up triage
  escalation.
- Test files in other packages (sub-waves 4d-4f), and `RowCapRunSpec` (202 lines, not over the limit).
- `.sql`/`.json` data fixtures under `backend/src/test/resources`.

## Impact

Test sources in `com.helio.services.{pipelines,proposals,alerts,auth}`; comment pointers to moved specs elsewhere in
the repo (two main-code scaladoc comments, other test files, a frontend and a helio-mcp test comment, one
`openspec/specs` line). More classes that each start EmbeddedPostgres add CI time; it is measured and recorded, and
the weights file keeps the shards balanced.
