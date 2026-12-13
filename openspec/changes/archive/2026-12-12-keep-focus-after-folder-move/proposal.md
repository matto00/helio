## Why

After a user moves an item with "Move to", the shared `MovePicker` unmounts and keyboard focus falls to the page body.
A keyboard or screen-reader user loses their place and has to tab from the top of the page. Cancelling has the same
effect. Every surface that uses the picker has the bug, so the fix belongs in the picker.

## What Changes

- The shared `MovePicker` manages focus for its whole life:
  - on open, focus moves to its first enabled option;
  - Escape cancels it, like its Cancel button;
  - on Cancel or Escape, focus returns to the control that opened it;
  - after a pick, focus goes to the moved item's "Move to" opener in its new place; when the item is not shown there
    (its new folder is collapsed), to that folder's header toggle; when the move fails and the item stays where it
    was, back to the opener.
- The six surfaces that use the picker (dashboards, sources and pipelines side lists; sources, pipelines and
  connectors overview tables) mark their opener, their list root and their folder header toggles so the picker can
  find the opener again after the row is re-rendered in another folder. No per-surface focus logic.
- No visual, layout, naming or API change. HEL-2078's 390 px picker placement and touch floor are unchanged.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `resource-folders`: adds a requirement that the Move to picker keeps keyboard focus on the sources, pipelines and
  connectors overview tables and on the sources and pipelines side lists.
- `dashboard-folders`: adds the same requirement for the dashboards context list.

## Impact

- `frontend/src/shared/folders/MovePicker.tsx` and a new focus helper beside it.
- Opener / scope / header markers in `FolderedTableBodies.tsx`, `SourceListTable.tsx`, `PipelineListTable.tsx`,
  `ConnectorRow.tsx`, `ResourceContextList.tsx`, `DashboardList.tsx` / `DashboardListRow.tsx`, `FolderHeader.tsx`,
  `DashboardFolderGroup.tsx` (forwards the header marker).
- New jest tests and keyboard-only Playwright specs. No backend, schema or migration change.
