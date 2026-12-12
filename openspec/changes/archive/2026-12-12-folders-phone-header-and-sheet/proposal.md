## Why

At 390 px the folder header's actions menu sits at the far end of a horizontally scrolling table row, so a phone user
must scroll sideways to rename or delete a folder. The phone item sheet lists items flat, so folders a user built on
desktop disappear on a phone (HEL-2035 follow-up).

## What Changes

- The folder header row in the sources, pipelines and connectors overview tables stays pinned to the visible width of
  its scroll container: the disclosure, name, count and actions menu are reachable at 390 px with no sideways scroll.
  The dashboards folder list gets the same guarantee (verified, fixed if it overflows).
- Folder header controls meet the DESIGN.md §3 44px touch floor under a coarse pointer.
- The phone item sheet (dashboards, sources, pipelines) groups items by the caller's folders of that kind, in folder
  creation order, then "Unfiled", with the same saved collapse state and one-time reveal of the active item's folder as
  the desktop side list. No folders: the flat list is unchanged.
- Shared pipelines keep their "Shared" subtitle and are grouped only by the grantee's own folders.
- Desktop (1280 px) rendering is unchanged.
- Fold-in (owner, 2026-12-12): the Move to picker row on the overview tables is pinned like the folder header, so the
  sources picker opens on screen at 390 px; all other picker placement stays HEL-2097.
- Fold-in (owner, 2026-12-12, covers HEL-2095): the pipelines list loads on a direct deep link, so the phone sheet and
  the desktop side list list the user's pipelines (own and shared) without in-app navigation.

## Capabilities

### New Capabilities

### Modified Capabilities
- `resource-folders`: folder headers stay reachable at phone width on every overview page.
- `mobile-dashboard-sheet`: the sheet groups items by folder; folder disclosure is allowed in the sheet.
- `data-pipelines-nav`: the pipelines list loads on a direct deep link (HEL-2095).

## Non-goals

- Folder management (create, rename, delete, move, drag) inside the phone sheet: it stays on the list pages.
- HEL-2079 (focus after a move) and HEL-2097 (Move to picker placement), except the pinned MovePicker row (fold-in).
  The other folder-table placement questions stay with HEL-2097.
- Connectors and chat in the sheet: connectors have no picker section, chat has no folders.
- Backend or API changes.

## Impact

Frontend only: `features/folders/ui/FolderedTableBodies.*`, `shared/folders/*`, `shared/chrome/MobileNavSheet*`,
`shared/chrome/usePickerSelection.ts`, `app/MobileShell.tsx`, related CSS tests, jest tests and a new e2e spec.
