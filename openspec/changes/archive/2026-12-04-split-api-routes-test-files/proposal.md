## Why

CONTRIBUTING.md caps a source file at ~400 lines. Fourteen Scala files under `backend/src/test` in the
`com.helio.api` root, `api/http`, `api/protocols` and the `api/routes` packages `auth`, `dashboards`, `mcp`, `panels`
and `patchsets` are over it (11,597 lines, identical at a6aaa3a54 and at the base eb0f0225e). This is sub-wave 4e
(HEL-1976). Sub-waves 4c (HEL-1974) and 4d (HEL-1975) established and passed the proof method this change reuses.

## What Changes

- Split each of the fourteen files into cohesive files at or under ~400 lines, by behaviour group:
  `ApiRoutesSpec` (3,742), `AuditMutationInstrumentationSpec` (1,229), `FormSubmitRoutesSpec` (818),
  `GoogleOAuthRoutesSpec` (735), `PublicDashboardRoutesSpec` (678), `DashboardPanelAclSpec` (658),
  `ExistenceNotLeakedRoutesSpec` (583), `ApiTokenAuthSpec` (572), `PipelineStepConfigCodecSpec` (485),
  `AssistantProposalToolSchemasSpec` (428), `MfaApiRoutesSpec` (422), `PatchSetStaleCheckRoutesSpec` (420),
  `McpRefreshFamilyRoutesSpec` (417), `DataSourceProtocolSpec` (410).
- Per-class lifecycle (EmbeddedPostgres start, Flyway, contexts, repos, services, stubs, route builders) and fixtures
  that two or more new classes need move into one support trait/object, not copied; every new DB-backed class still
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
- Test files in other packages (other sub-waves; `api/routes/pipelines` and `api/routes/sources` are 4f).
- `.sql`/`.json` data fixtures under `backend/src/test/resources`; Flyway migrations.
- Re-partitioning CI shards by hand (HEL-1936 owns the re-measure).

## Impact

Test sources in `com.helio.api`, `com.helio.api.http`, `com.helio.api.protocols.*` and
`com.helio.api.routes.{auth,dashboards,mcp,panels,patchsets}`; comment pointers to moved specs elsewhere in the repo;
`backend/project/test-suite-weights.tsv`. More classes that each start EmbeddedPostgres add CI time; it is measured
and recorded, and the weights file keeps the shards balanced.
