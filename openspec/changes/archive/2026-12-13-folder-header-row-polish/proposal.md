## Why

Folder header rows on the sources overview table are reported 60 px tall against 52 px on the pipelines and connectors
tables, and the phone navigation sheet's Unfiled title sits about 1 px out of line with the folder rows. Both were found
while delivering HEL-2078 and make the three folder surfaces look inconsistent.

## What Changes

- Folder header rows on the sources, pipelines and connectors overview tables render at one shared height at 1280 and
  390 px, in light and dark themes and in both densities. The height chosen is justified against DESIGN.md's control
  height tokens and measured in the running app before and after.
- The phone navigation sheet's Unfiled title lines up with the folder header rows (same text start and chevron column
  geometry).
- A geometry e2e guard that fails on the current heights/offset and passes after the fix.

## Non-goals

- The sources table's 840 px phone layout with folders (HEL-2106) and the overview table widths (HEL-2078) are unchanged.
- Item row heights are unchanged unless the measurement shows the item row, not the header, is the cause; any such
  change is stated in design.md with its measurement.
- The folder move-error row e2e (HEL-2108).

## Capabilities

### New Capabilities

### Modified Capabilities

- `resource-folders`: adds a requirement that folder header rows have one height across the three overview tables.
- `mobile-dashboard-sheet`: adds a requirement that the Unfiled title lines up with the folder header rows.

## Impact

- CSS only: `frontend/src/features/folders/ui/FolderedTableBodies.css`, `frontend/src/features/sources/ui/SourceListTable.css`
  and/or the pipelines/connectors table CSS, `frontend/src/shared/chrome/MobileNavSheetFolders.css`.
- New e2e spec under `e2e/`. No API, schema or backend change.
