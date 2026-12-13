## Why

At phone width the shared Move to picker opens as a row under the item (pinned to the scroller's left edge on the
overview tables), not at the control that opened it, and it never says which item is being moved. On a phone a user
cannot tell what they are filing. The owner also folded three HEL-2078 leftovers into this ticket: the painted 44x44
picker buttons (DESIGN.md §3 forbids growing a button for the touch floor), an unasserted deep-link request count, and
a missing no-folder geometry check that let a CI-only regression through.

## What Changes

- At the phone shell width (`(max-width: 768px)`, `useIsPhoneShell`), the shared `MovePicker` opens as a bottom sheet
  built on the shared `BottomSheet` primitive (DESIGN.md §10, with a new additive default-off content-height option),
  titled "Move <item name> to", on every surface that renders it (dashboards
  list, sources and pipelines side lists, sources, pipelines and connectors overview tables). Its options and Cancel are
  full-width 44 px rows (DESIGN.md §3 "grow the box" for picker rows).
- Above the phone width the picker renders exactly as today (same markup, same placement); desktop is unchanged.
- Every HEL-2079 focus behaviour is kept in both modes: open focuses the first enabled option, Escape and Cancel return
  focus to the opener, a pick puts focus on the moved item's opener (or the destination folder's header toggle), a
  failed move returns focus to the opener, never the body.
- The dashboards list picker's group gets an item-naming accessible name ("Move <name> to folder"), like the other
  surfaces.
- The in-place picker's compact options and Cancel drop HEL-2078's painted `min-width/min-height: 44px` and use a sized
  `::after` hit expander with the tiling gap, under the `(max-width: 768px), (pointer: coarse)` touch gate — only if
  the bisected hit extent stays >= 44 px; otherwise the painted boxes stay and the reason is recorded.
- `e2e/hel2078-deeplink-pipelines-list.spec.ts` asserts exactly one pipeline-list request at 390 and 1280 px.
- `e2e/hel2078-overview-widths.spec.ts` gains a check that a table with no folders keeps its base geometry at 375 and
  390 px.

## Capabilities

### New Capabilities

### Modified Capabilities
- `resource-folders`: the Move to picker's phone-width placement (a sheet naming the item, on every surface) and its
  touch-floor mechanism change; the HEL-2078 "pinned like the folder header" and HEL-2079 "opens where HEL-2078 placed
  it" wording is superseded at phone width.

## Impact

- Frontend only: `frontend/src/shared/folders/MovePicker.tsx` (+ a new sheet stylesheet), the three JSX call sites
  serving six surfaces (item name prop; at 390 px only the three overview tables render the picker), `FolderedTableBodies.css` / `DashboardList.folders.css` (hit areas), jest for `MovePicker`, new e2e spec(s)
  for HEL-2097, and the two hel2078 specs above.
- No backend, schema, API or migration change.
