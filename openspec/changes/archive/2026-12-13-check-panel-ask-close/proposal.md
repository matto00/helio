## Why

The `usePanelAskState` test "opens for the requested panel and closes keeping the panel" never closes the ask, so a
regression that clears the panel on close (which would unmount the ask drawer mid-close in `App.tsx`) passes unnoticed.

## What Changes

- The existing test gains a close step and asserts that after closing, the ask is not open and still carries the panel
  (and dashboard) it was opened for.
- The test harness `Shell` gains a close control wired to `closeAsk`, and its rendered state includes the dashboard id.
- A red run against a mutated `closeAsk` that clears the panel is committed as `.txt` evidence.
- No production code changes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Test-only change; `.openspec.yaml` sets `skip_specs: true`.

## Impact

- `frontend/src/features/ask/usePanelAskState.test.tsx` only (plus the red-run evidence file).

## Non-goals

- Renaming the test (the hook keeps the panel on close by design, so the name is correct).
- Any change to `usePanelAskState.ts`, `App.tsx` or `AskDrawer`.
