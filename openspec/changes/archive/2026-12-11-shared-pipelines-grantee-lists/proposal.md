## Why

A pipeline shared with someone (viewer or editor grant) never appears on their Pipelines page or in the side list:
`GET /api/pipelines` returns only owned pipelines. HEL-2035 already lets a grantee file a shared pipeline in their own
folders, but only through the API. Sources cannot be shared at all today; source sharing moved to HEL-2092 by owner
ruling (escalation HEL-2077-1797045540866-e4a81c, answer 1: `split-pipelines-first`).

## What Changes

- `GET /api/pipelines?include=shared` returns the caller's own pipelines plus every pipeline on which they hold a
  named `viewer` or `editor` grant. Every list item carries `accessRole` (`owner`, `editor` or `viewer`). Without
  `include=shared` the list stays owner-only (it only gains `accessRole: "owner"` on each item), so MCP, workspace
  context and assistant callers see the same pipelines as before.
- Access is evaluated on every request; a revoked grant drops the pipeline from the list and from the grantee's
  folder filings. A stranger never sees it.
- The Pipelines page and the pipelines side list request `include=shared`, mark shared rows "Shared" (the dashboard
  marker), and offer Move to and drag for shared rows. Owner-only row actions (Share, Delete) are hidden on them.
- The phone picker sheet and desktop breadcrumb include shared pipelines, subtitled "Shared". Every other client
  reader of the pipeline list (onboarding, palette, recent visits, output picker) keeps seeing owned pipelines only.
- Schema `pipeline-summary` gains `accessRole`; new seam fixtures for the shared list.
- Folded in by owner triage: the pipeline Shared pill is held equal to the dashboard badges by test, the seam fixture
  uses root ids distinct from pipeline ids, and the unused `fetchPipelines()` export is removed.

## Non-goals

- Any source sharing, source list change or `data_sources` policy change (HEL-2092).
- Connector sharing; public or share-token pipeline access; any change to what a grantee may do on the pipeline
  detail page.
- Showing shared pipelines in the command palette, MCP or workspace context.

## Capabilities

### New Capabilities

- `pipeline-grantee-list`: the shared-inclusive pipeline list, its roles and the grantee's list UI.

### Modified Capabilities

- `resource-folders`: a grantee's shared pipelines appear on the Pipelines overview and side list and can be moved
  into the grantee's own folders.

## Impact

- Backend: `PipelineRoutes` list route, `PipelineService`/`PipelineRepository` list read, `PipelineSummaryResponse`.
- Frontend: pipelines service/thunk/slice/selectors, `PipelineListTable`, `ResourceContextList`, list consumers.
- Contracts: `schemas/pipelines/pipeline-summary.schema.json`, `shared-test-fixtures/`.
- Tests: NOBYPASSRLS RLS spec (grantee, revoked, stranger), seam spec, jest, e2e `hel2035-resource-folders`.
- No migration.
