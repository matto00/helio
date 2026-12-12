## Why

`GET /api/dashboards/:id/panels` resolves each live Output panel's `dataAsOf` and orphaned control ids with
per-panel reads: `outputRepo.findByIdInternal` (twice for a panel with controls) and `pipelineRepo.findByIdInternal`.
`PanelListStatementCountSpec` pins 34 privileged-pool statements for 12 Output panels. The cost grows with the panel
count on the app's one panel-read path.

## What Changes

- `PublicPanelListResolver` reads every live bound Output in ONE statement (`OutputRepository.findByIdsInternal`) and
  every pipeline those Outputs belong to in ONE statement (`PipelineRepository.findByIdsInternal`), both existing
  privileged-pool batch reads (HEL-1786), after the existing standing statement. Per-panel `dataAsOf` and orphan
  resolution then work from the in-memory maps.
- `PanelListStatementCountSpec` pins the lower count, adds a second seed with more panels (same dropdown-control count)
  that must give the same count, and stays failable.
- No response, schema, route or access change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Pure performance refactor; `skip_specs: true`.

## Impact

- `backend/src/main/scala/com/helio/api/routes/dashboards/PublicPanelListResolver.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/PanelListStatementCountSpec.scala` and new golden/access specs.

## Non-goals

- Batching the per-dropdown-control cardinality read in `OutputControlsValidator` (one per dropdown control, not an
  Output or pipeline read). Measured and stated as a residual; a follow-up triage if worth it.
- Batching the dashboard row read (`storedLayoutFor`), already one statement.
- Any change to who is admitted, what a removed panel shows, or field content.
