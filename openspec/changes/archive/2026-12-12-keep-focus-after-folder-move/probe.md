# Probe (task 1.1)

## Render sites (from the tree, `grep -rn "<MovePicker"`)

Three JSX sites, six surfaces:

- `features/folders/ui/FolderedTableBodies.tsx` -> sources, pipelines and connectors overview tables;
- `app/shell/ResourceContextList.tsx` -> sources and pipelines side lists;
- `features/dashboards/ui/DashboardListRow.tsx` -> dashboards context list.

No file under `app/shell` for the phone sheet references `MovePicker`: the phone sheet renders none.

## Focus at open and after pick / Cancel (unchanged code)

Observed through the keyboard-only specs run against the unchanged code (`red-run-e2e.txt`), not by a separate
hand probe:

- After activating "Move to…" from an `ActionsMenu` item (dashboards, both side lists, connectors) the picker's first
  option is `inactive` (focus is not on it); the menu item that held focus was removed by the same commit.
- From a table "Move to" button the picker's first option is also not focused (focus stays on the opener button).
- After a pick or Cancel, the opener / folder toggle is `inactive` on all six surfaces (`Received: inactive`), and
  Escape leaves the picker open (`toHaveCount(0)` fails with 1).

`inactive` is Playwright's wording for "not the active element"; it does not itself distinguish `body` from some other
element. D1's claim that it is `body` rests on the removed-node argument in design.md (a removed focused node leaves
`document.activeElement` on `body`).

## Note for HEL-2097 (task 4.4)

- The picker now focuses its first enabled option on open with default scroll; HEL-2078's 390 px picker specs
  (`hel2078-move-picker-pinned`) stayed green, so `preventScroll` was not needed.
- The dashboards picker still carries the generic group name "Move to" (the specs find it by that name); the side lists
  and tables name the item ("Move <name> to folder"). Naming it in the dashboards list is HEL-2097's.
- At 390 px the three tables pass pick and Escape with focus landing on the opener in the pinned row's own table.
- Moving the OPEN dashboard into a collapsed folder reveals that folder (`useFolderReveal`), so focus lands on the
  opener there, not the header; the header case needs a different open item.
