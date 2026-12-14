## Why

A frontend-jest test that asserts the dataset row grid has exactly one `tabindex="0"` cell on initial render failed
twice on main on 2026-12-13 (0 tabbable cells found, file took 23-25 s on a slow CI leg). A flaky gate either hides a
real accessibility gap (the grid briefly offers no tab stop) or trains people to rerun red CI. Either way it must be
fixed at its cause.

## What Changes

- Establish, by a probe, why the grid can render rows with no `tabindex="0"` cell (candidate: the default active cell
  is set in a passive `useEffect` after the rows commit, so a render with rows and no active cell is observable).
- If the product has that render-order gap, close it in the product so every render that shows rows also shows exactly
  one tab stop. If instead the test reads too early, make it wait on the condition the product guarantees.
- Commit a red probe that reproduces the failure before the fix, then show it green after, and show the test file
  passing repeated runs with 3 jest workers under CPU load.

## Non-goals

- No longer timeouts, retries, or `jest.retryTimes`.
- No change to the grid's keyboard model, paging, or editing behaviour beyond the tab-stop timing.
- No change to the other DatasetRowGrid test files except where the same root cause applies.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. `openspec/specs/dataset-row-grid/spec.md` already requires exactly one roving `tabindex="0"` target at a time;
this change fixes a violation (or a test that misreads it), not the requirement. `skip_specs: true`.

## Impact

- `frontend/src/features/sources/ui/` (DatasetRowGrid hooks and/or `DatasetRowGridFocusAndConflict.test.tsx`).
- Possibly `frontend/src/shared/ui/DataGrid*` if the active-cell fallback belongs there.
- No backend, schema, or API change.
