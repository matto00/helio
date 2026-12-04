## Why

CONTRIBUTING.md caps a source file at ~400 lines. Eight Scala files under `backend/src/test` in the
`com.helio.api.routes.pipelines` and `com.helio.api.routes.sources` packages are over it (10,755 lines, identical at
a6aaa3a54 and at the base 1dcda84e7). They are the last files under `backend/src/test` over the limit. This is
sub-wave 4f (HEL-1977). Sub-waves 4c, 4d (HEL-1975) and 4e (HEL-1976) established and passed the proof method this
change reuses.

## What Changes

- Split each of the eight files into cohesive files at or under ~400 lines, by behaviour group:
  `DataSourceRoutesSpec` (2,870), `PipelineStepRoutesSpec` (2,163), `OutputRoutesSpec` (2,159),
  `PipelineRunRoutesSpec` (1,261), `PipelineAnalyzeRoutesSpec` (731), `PipelineAnalyzeProposalRoutesSpec` (705),
  `PipelineAclSpec` (442), `PipelineRootRoutesSpec` (424).
- Per-class lifecycle (EmbeddedPostgres start, Flyway, contexts, repos, services, stubs, route builders) and fixtures
  that two or more new classes need move into support traits/objects, not copied; every new DB-backed class still
  owns its own database for its own lifetime.
- `backend/project/test-suite-weights.tsv`: remove replaced suite names, add the new ones, with values from the PR's
  own CI timings plus max(1.0 s, measured per-class setup).
- Comment/scaladoc pointers elsewhere in the repo that name a moved test are updated.
- Structure only: assertions, fixture values, timeouts and full test names (`<subject> should <title>`) do not change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a test-code refactor with no behaviour change (`skip_specs: true`).

## Non-goals

- Any behaviour, flake or production-code change. A defect found while splitting becomes a follow-up triage
  escalation.
- Test files in other packages.
- `.sql`/`.json` data fixtures under `backend/src/test/resources`; Flyway migrations.
- Re-partitioning CI shards by hand (HEL-1936 owns the re-measure).

## Impact

Test sources in `com.helio.api.routes.pipelines` and `com.helio.api.routes.sources`; comment pointers to moved specs
elsewhere in the repo; `backend/project/test-suite-weights.tsv`. More classes that each start EmbeddedPostgres add CI
time; it is measured and recorded, and the weights file keeps the shards balanced.
