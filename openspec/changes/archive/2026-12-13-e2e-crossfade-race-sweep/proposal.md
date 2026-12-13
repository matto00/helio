## Why

HEL-2064 showed that a bare `.first()` grid locator read straight after a dashboard navigation can resolve inside the
outgoing `.crossfade__skeleton` layer, measuring a stub grid or a null box. Two more specs read grid item boxes with bare
locators and were never checked; a silent race there means intermittent CI failures that look like flakes.

## What Changes

- Decide, from a deterministic probe (HEL-2064's skeleton hold), whether `e2e/hel1260-orphan-owner-repair.spec.ts` and
  `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts` can read a box while the skeleton layer is mounted. Record the
  reasoning per spec (and per read site).
- A spec that can: switch its grid reads to `LIVE_GRID_ITEMS`/`LIVE_GRID`, red-first under the hold. A spec that cannot:
  leave it unchanged and record why.
- Add a JSDoc caveat to `LIVE_GRID_ITEMS` and `LIVE_GRID` in `e2e/support/panelGridReady.ts`: they assume
  `/dashboards/:id` has exactly one `.crossfade__layer` around the grid.
- Sweep the other e2e specs for the same pattern and record hits as follow-up candidates (`sweep.md`).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change: no product behaviour changes (`skip_specs: true`).

## Impact

- `e2e/support/panelGridReady.ts` (JSDoc only).
- Possibly `e2e/hel1260-orphan-owner-repair.spec.ts` and/or `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts`.
- No frontend, backend, schema or migration change.

## Non-goals

- Fixing other specs found by the sweep, unless the fix is the identical one-locator change.
- Changing the `Crossfade` component or the skeleton's timing.
