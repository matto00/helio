## Why

A failed request for a dataset's rows is stored in the slice and never shown: the grid renders "This dataset has no rows
yet.", which reads as lost data. The same gap hides other failures of the same requests: a failed schema request leaves
both sections at "Loading…" for good, a failed Refresh says nothing, and a row that was saved is reported as "Failed to add
the row" when only the reload after it failed, so a second Save adds it twice.

## What Changes

- The grid shows a load failure as the shared error banner with Retry, never as an empty dataset. Rows already on screen
  stay. A 403 or 404 has its own text and no Retry.
- Retry repeats the request that failed (this page, next page, previous page).
- While no rows could be loaded, "Add row" is unavailable.
- A saved row whose reload failed is reported as added; a conflict whose re-read failed is reported instead of dropped.
- The schema editor shows a failed schema load with Retry, and does not treat an unknown row count as an empty dataset: it
  asks before a field is removed.
- The grid and the schema editor reset when another dataset is opened.
- An empty dataset still shows "This dataset has no rows yet."

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `dataset-row-grid`: load failures are shown, with retry.
- `dataset-management-ui`: a failed schema load is shown; an unknown row count is not an empty dataset.

## Non-goals

- Listing an unreadable row with a mark (split off: needs the backend and HEL-2270).
- Backend, API or migration changes.
- A new error component or style.

## Impact

`frontend/src/features/sources/state/datasetRows*.ts`, `ui/DatasetRowGrid*.tsx`, `ui/useDatasetRowGrid*.ts(x)`,
`ui/DatasetSchemaEditor.tsx`, two keys in `ui/SourceDetailPanel.tsx`, tests, one e2e spec.
