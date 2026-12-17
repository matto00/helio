## Why

A deleted panel keeps its staged edit in `pendingPanelUpdates`. Every later batch save sends that id,
`POST /api/panels/updateBatch` answers 404 for the whole batch, and edits on every other panel can never be saved:
a reload loses them with no message (HEL-2171).

## What Changes

- A successful panel delete drops that panel's staged edit. A failed delete keeps it.
- A same-dashboard panel list read (the refresh that follows an applied change set, which can delete panels) drops
  staged edits for panels the server no longer returns.
- A batch save that answers 404 reads the dashboard's panel list once and drops staged edits for panels the server
  no longer knows (a panel deleted by another client), so the next save sends the rest. If nothing was dropped,
  every staged edit is kept and the save keeps failing visibly, as today.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `panel-write-accumulator`: staged edits for a panel that no longer exists are dropped, so they never block the
  batch save of the other panels.

## Impact

- Frontend only: `frontend/src/features/panels/state/` (slice reducers, lifecycle cases) and
  `frontend/src/features/panels/hooks/usePanelUpdatesFlush.ts`.
- No API, schema or migration change. `updateBatch` keeps answering 404 for an unknown id.

## Non-goals

- Changing the server's all-or-nothing 404 for `updateBatch` (an API contract change).
- Saving a deleted panel's own edits, or warning about them before a delete.
- Any change to layout saves (`useLayoutSave`) or to the assistant/proposal surfaces themselves.
