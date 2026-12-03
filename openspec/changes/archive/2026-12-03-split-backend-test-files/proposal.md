## Why

CONTRIBUTING.md caps a source file at ~400 lines. Twelve Scala files under `backend/src/test` in the `domain`, `spark`
and `testsupport` packages are over it (9,867 lines at a6aaa3a54). This is sub-wave 4a (HEL-1972) of HEL-1948. The
owner ruled on 2026-12-03 for six package sub-waves, one PR each, with 4a first.

## What Changes

- Split each of the twelve files into cohesive files at or under ~400 lines, by behaviour group:
  `InProcessPipelineEngineSpec` (2,839), `PipelineAnalyzeServiceSpec` (1,593), `ExpressionEvaluatorSpec` (856),
  `SchemaInferenceEngineSpec` (768), `AnalyzeSchemaWarningsSpec` (569), `PipelineStepRequiredConfigSpec` (547),
  `InProcessPipelineEngineTreeWalkSpec` (493), `ConvertFormatStepSpec` (485), `SparkJobSubmitterSpec` (463),
  `ReadOnlySqlGuardSpec` (434), `AggregateStepSpec` (414), and the shared fixture `testsupport/DraftRaceFixture` (406).
- Private helpers that two or more of the new specs use move into a test-support file, not copied.
- `backend/project/test-suite-weights.tsv`: remove the replaced suite names and add the new ones, so CI's backend
  shards stay balanced. The new values come from the PR's own CI timings.
- Structure only: the test bodies, assertions and full test names (`<subject> should <title>`) do not change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a test-code refactor with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour or flake fix. A defect found while splitting becomes a follow-up triage escalation.
- Production code under `backend/src/main`.
- Test files in other packages (sub-waves 4b-4f, HEL-1973..HEL-1977).
- `.sql`/`.json` data fixtures under `backend/src/test/resources`.

## Impact

Test sources in `com.helio.domain.{engine,steps,connectors}`, `com.helio.spark` and `com.helio.testsupport`. The four
`DraftSave*Spec` consumers of `DraftRaceFixture` (in `api/routes/pipelines`) keep compiling against an unchanged API.
`test-suite-weights.tsv` changes. Classes that start EmbeddedPostgres or Spark once per class add per-class setup when
split; the extra time is measured and recorded.
