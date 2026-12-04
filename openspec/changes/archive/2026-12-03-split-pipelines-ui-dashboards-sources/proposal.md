## Why

At 0af9138a6, 29 tracked files in the `frontend/src/features/pipelines/ui/` subfolders, `features/dashboards/` and
`features/sources/` are over CONTRIBUTING.md's ~400-line limit (16,300 lines, plus one generated jest snapshot that is
excluded). This change is sub-wave 3c (HEL-1967) of the frontend file-length cleanup, one PR per sub-wave by owner
ruling. It reuses the confirmed method of sub-waves 3a and 3b.

## What Changes

- Split the 10 over-limit source modules into cohesive sibling modules: two slices (`dashboardsSlice.ts`,
  `datasetRowsSlice.ts`), one service (`dataSourceService.ts`), one types/readers module (`outputConfigTypes.ts`), one
  multi-component module (`OutputKindFields.tsx`) and five single-component modules (`DatasetRowGrid.tsx`,
  `DashboardList.tsx`, `AddSourceModal.tsx`, `OutputEditorSheet.tsx`, `PipelineScheduleDialog.tsx`). Each original path
  keeps its full export list, so no importer has to change.
- Split the 4 over-limit stylesheets (`DashboardList.css`, `PipelineMobile.css`, `PipelineSpine.css`,
  `PipelineSpineHeader.css`) into ordered parts behind import-only entries, built CSS byte-identical.
- Split the 15 over-limit jest test files into `<stem>.<topic>.test.ts(x)` parts, every test title, describe chain,
  hook and body moved verbatim, with shared declarations and mock factory bodies in helpers under the feature's
  `test/` folder (3b's owner ruling D4a).
- Repoint working name-pinned references (tests that read a stylesheet by path, the pipeline hover-gating file list and
  reveal allowlists, the elevation-token exception list, line-number citations) so every guard still sees exactly
  what it saw before.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor; `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: the 29 files and their new siblings under `frontend/src/features/{dashboards,sources}/**` and
  `frontend/src/features/pipelines/ui/*/**`, new test helpers under `features/{dashboards,sources,pipelines}/test/`,
  and the guards named in design D5. No backend, schema, CI or release change.
- Identical jest title multiset, identical export surfaces, identical rendered DOM in every existing test of a split
  component, identical built CSS, unchanged jest snapshot file.

## Non-goals

- No behaviour or visual change, no bug fix, no flake fix (raised as follow-up triage).
- The tidy ticket's other items (config-less fixtures, `feedingOutputIds` cast, `DashboardRefreshLine` selector).
- Every over-limit file outside this scope (3d, 3e), and the generated snapshot
  `OutputEditorSheet.openingState.test.tsx.snap`.
