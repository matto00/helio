# HEL-2079: Keep keyboard focus after moving an item to a folder

## Description

Found while delivering HEL-2035 (folders for sources, pipelines and connectors).

After you move an item to a folder with Move to, keyboard focus drops to the page body. A keyboard or screen-reader
user loses their place. The shared `MovePicker` is behind this on all five surfaces that use it.

(Premise check, 2026-12-12: the tree shows six surfaces, not five: the dashboards, sources and pipelines side lists, and
the sources, pipelines and connectors overview tables. Scope is every surface that uses `MovePicker`.)

## Acceptance criteria

- After a move, focus goes to a sensible place: the moved item in its new folder, or the control that opened the picker
  if the item is no longer visible. Explain the choice in design.md.
- Cancelling the picker returns focus to the control that opened it.
- One fix in the shared picker covers every surface. The tests are keyboard-only, red-first, and cover each surface.

## Driver brief (claims, verified in planning)

- HEL-2078 (611952caa) pinned the overview-table picker inside `.folder-table__pin` at 390 px with a 44x44 touch floor
  (its design D11). Its 390 px picker tests stay green.
- Cancel and Escape return focus to the opener. Prove keyboard-only, red first, per surface, at 1280 px and at 390 px
  where the surface exists; screen-reader naming must not regress.
- HEL-2097 (picker placement at 390 px, the picker not naming the item) is queued after this ticket and touches the
  same component. Its scope is not taken here.
