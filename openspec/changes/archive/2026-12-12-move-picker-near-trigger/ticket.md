# HEL-2097: Move to picker opens away from its trigger at 390 px

## Description

Found while delivering HEL-2077. The layout comes from HEL-2035.

At 390 px, the shared Move to picker opens away from the button that opened it, so on a phone it is not clear which
item you are moving.

## Acceptance criteria

- At 390 px, the picker opens next to its trigger, or as a sheet that names the item being moved, on every surface that
  uses the shared picker.
- Desktop placement is unchanged.
- Prove it red first in the running app, in both themes, at 390 and 1280 px.
- Coordinate with HEL-2078 (folders at 390 px) and HEL-2079 (focus after a move), which change the same picker area.

### Added by the owner in triage (comment, 2026-12-12), each is acceptance scope

State after HEL-2078 (PR #1439, merged 611952caa): the three overview-table Move to pickers (sources, pipelines,
connectors) now open on screen at 390 px, pinned inside `.folder-table__pin`. They open below the item's row, not at
the Move to button, and they don't name the item. The side-list pickers are unchanged.

1. **Hit areas.** The picker options and Cancel are painted 44x44 boxes under a coarse pointer (HEL-2078 design D11).
   DESIGN.md §3 prefers an invisible `::after` hit area. Switch to that if it keeps the 44 px touch target.
2. **Deep-link request count.** HEL-2078's 390 px deep-link test only logs the number of pipeline-list requests. Assert
   that it is exactly 1.
3. **Tables without folders.** Add a check to the hel2078 width spec that a table with no folders keeps its base
   geometry at 375 and 390 px. CI caught a regression here (`hel1605-row-delete-confirm` "375px: I14") that the local
   specs missed, because every hel2078 spec seeds folders.

HEL-2079 (keyboard focus after a move, merged 66f1049f2) touches the same `MovePicker`; every focus behaviour it shipped
must be kept.
