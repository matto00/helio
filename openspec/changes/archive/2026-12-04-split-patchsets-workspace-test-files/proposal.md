## Why

CONTRIBUTING.md caps a source file at ~400 lines. Sixteen Scala files under `backend/src/test` in
`services/{patchsets,workspace,assistant,sources}` are over it (10,309 lines, identical at a6aaa3a54 and at the base
7856c18dc). This is sub-wave 4d (HEL-1975). Sub-waves 4b (HEL-1973) and 4c (HEL-1974) established and passed the
proof method this change reuses.

## What Changes

- Split each of the sixteen files into cohesive files at or under ~400 lines, by behaviour group:
  `PatchSetApplyServiceSpec` (1,346), `WorkspaceContextServiceSpec` (1,249), `DataSourceServiceSpec` (1,104),
  `AssistantToolExecutorSpec` (772), `PatchSetPreviewServiceSpec` (750), `SourceServiceSpec` (626),
  `WorkspaceTeardownServiceSpec` (567), `FormAndConversationObjectDrainSpec` (464), `PatchSetUndoDatasetLaterWorkSpec`
  (455), `WorkspaceContextServiceApplyBudgetSpec` (447), `RefinementServiceSpec` (444),
  `WorkspaceContextServiceComputeColumnStatsSpec` (438), `WorkspaceSearchServiceSpec` (414),
  `PatchSetPreviewWriteParitySpec` (413), `PatchSetUndoInlineDatasetLaterWorkSpec` (411),
  `ConnectorCompletionServiceSpec` (409).
- Per-class lifecycle (EmbeddedPostgres start, Flyway, contexts, repos, services, stubs) and fixtures that two or
  more new classes need move into one support trait/object, not copied; every new class still owns its own database
  for its own lifetime.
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
- Test files in other packages (other sub-waves), and the shared `testsupport/AssistantStandingsFixture` (271 lines,
  not over the limit; it is reused, not edited, unless a pointer comment names a moved spec).
- `.sql`/`.json` data fixtures under `backend/src/test/resources`.

## Impact

Test sources in `com.helio.services.{patchsets,workspace,assistant,sources}`; comment pointers to moved specs
elsewhere in the repo; `backend/project/test-suite-weights.tsv`. More classes that each start EmbeddedPostgres add CI
time; it is measured and recorded, and the weights file keeps the shards balanced.
