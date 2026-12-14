# HEL-2127 measurements

Taken in the running app (dev server 7559, lane DB) by `e2e/hel2107-folder-header-heights.spec.ts`, which logs `M|...`
lines of `getBoundingClientRect().height`: the first folder's header row, its pin (`.folder-table__pin`), disclosure
toggle, actions trigger, the Unfiled header row and its static title, and the first item row, one folder plus one
unfiled item per table. Light and dark are identical in every cell (8 combos x 3 tables measured). Raw before run:
`red-run.txt`.

## Before (unchanged CSS, main at 8fb38903e), heights in px

| Width | Density | Table | folder header | pin | toggle | trigger | Unfiled header | Unfiled title | item |
| ----- | ------- | ----- | ------------- | --- | ------ | ------- | -------------- | ------------- | ---- |
| 1280 | Comfortable | sources | 45 | 44 | 26 | 28 | 43 | 26 | 42 |
| 1280 | Comfortable | pipelines | 44.5 | 44 | 26 | 28 | 42.5 | 26 | 41.5 |
| 1280 | Comfortable | connectors | 44.5 | 44 | 26 | 28 | 42.5 | 26 | 48.5 |
| 1280 | Compact | sources | 37 | 36 | 26 | 28 | 35 | 26 | 34 |
| 1280 | Compact | pipelines | 36.5 | 36 | 26 | 28 | 34.5 | 26 | 33.5 |
| 1280 | Compact | connectors | 36.5 | 36 | 26 | 28 | 34.5 | 26 | 40.5 |
| 390 | Comfortable | sources | 61 | 60 | 44 | 28 | 61 | 44 | 42 |
| 390 | Comfortable | pipelines | 60.5 | 60 | 44 | 28 | 60.5 | 44 | 52.5 |
| 390 | Comfortable | connectors | 60.5 | 60 | 44 | 28 | 60.5 | 44 | 49 |
| 390 | Compact | sources | 53 | 52 | 44 | 28 | 53 | 44 | 34 |
| 390 | Compact | pipelines | 52.5 | 52 | 44 | 28 | 52.5 | 44 | 44.5 |
| 390 | Compact | connectors | 52.5 | 52 | 44 | 28 | 52.5 | 44 | 41 |

Cause of the Unfiled gap (probe-confirmed, systematic-debugging): it exists ONLY above the touch gate, 2 px on every
table, density and theme. A folder header's tallest child is the 28 px (`--control-sm`) actions trigger; the Unfiled
header has no actions menu, so its tallest box is `.dashboard-list__folder-static-title` at 26 px (text-sm line plus
`--space-1` padding). Under the gate both children are 44 px (`min-height: 44px`), so the headers match at 390 px (both
60.5 / 52.5). The design hypothesis is confirmed.

## Decisions (basis)

- Phone header height: the 44 px disclosure row itself, in both densities. DESIGN.md "The 44px touch floor": a
  full-width list/menu row grows the box to 44 px and "a 44px row is the phone idiom"; the folder disclosure is that
  row (HEL-2078), so density padding on top adds height but no target area (the 16 px/8 px of padding were 60.5/52.5
  vs the phone sheet's 44 px folder rows and item rows of 34-52.5). "Density (HEL-1572)" ("touch layouts keep the 44px
  minimum") is a floor, not a ban on padding above it, and is supporting context only. Rejected: keeping 60.5; density
  padding scaled under the gate (52/44); shrinking the disclosure below 44 px with an expander (HEL-2078 chose the
  grown box so its hit region cannot overlap the rows beneath).
- Unfiled = folder header: the overview Unfiled title takes `min-height: var(--control-sm)` (the token of the tallest
  child in the folder header) above the touch gate, scoped under `.folder-table__pin` (the side list's static title is
  untouched). The 44 px is restated inside the gate at equal specificity, or the (0,2,0) ungated rule would shrink the
  phone Unfiled header (the specificity hazard the design named).
- OVERTURNED in part by measurement (C1): the design planned `padding-block: 0`. With 0, the neighbour guard
  `hel2078-folder-header-pinned` "folder header controls meet the 44 px touch floor" fails on the CONNECTORS table
  (light and dark): the actions trigger's bisected y hit extent is 43.5 px (floor 43.75). Probe: connectors' column
  header is 30.5 px, so the header row sits at y=182.5; the pin (183..227) outruns its cell by 0.5 px and the next row's
  cell wins hit-testing from y=226.25. Sources and pipelines (whole-pixel offsets) measured 44.5. The header pin is
  therefore `padding-block: 0 0.5px` under the gate (half the 1 px collapsed row border; no token exists for a hairline
  half); the trigger extent then measures 44 (connectors) / 44.5 (the others) and the row is 45.5 (sources) / 45
  (pipelines, connectors) instead of 44.5. The guard accepts 43.5..46 at 390 px (44 px row + 1 px border + the 0.5 px).

## After (final CSS), heights in px (light = dark)

| Width | Density | Table | folder header | pin | toggle | trigger | Unfiled header | Unfiled title | item |
| ----- | ------- | ----- | ------------- | --- | ------ | ------- | -------------- | ------------- | ---- |
| 1280 | Comfortable | sources | 45 | 44 | 26 | 28 | 45 | 28 | 42 |
| 1280 | Comfortable | pipelines | 44.5 | 44 | 26 | 28 | 44.5 | 28 | 41.5 |
| 1280 | Comfortable | connectors | 44.5 | 44 | 26 | 28 | 44.5 | 28 | 48.5 |
| 1280 | Compact | sources | 37 | 36 | 26 | 28 | 37 | 28 | 34 |
| 1280 | Compact | pipelines | 36.5 | 36 | 26 | 28 | 36.5 | 28 | 33.5 |
| 1280 | Compact | connectors | 36.5 | 36 | 26 | 28 | 36.5 | 28 | 40.5 |
| 390 | Comfortable | sources | 45.5 | 44.5 | 44 | 28 | 45.5 | 44 | 42 |
| 390 | Comfortable | pipelines | 45 | 44.5 | 44 | 28 | 45 | 44 | 52.5 |
| 390 | Comfortable | connectors | 45 | 44.5 | 44 | 28 | 45 | 44 | 49 |
| 390 | Compact | sources | 45.5 | 44.5 | 44 | 28 | 45.5 | 44 | 34 |
| 390 | Compact | pipelines | 45 | 44.5 | 44 | 28 | 45 | 44 | 44.5 |
| 390 | Compact | connectors | 45 | 44.5 | 44 | 28 | 45 | 44 | 41 |

Phone folder header, before -> after: Comfortable 61 / 60.5 / 60.5 -> 45.5 / 45 / 45; Compact 53 / 52.5 / 52.5 -> 45.5
/ 45 / 45 (the 44 px disclosure row plus the row border). Both densities now give the same height, inside the item-row
range (34-52.5) and next to the phone sheet's 44 px folder rows. 1280 px folder headers and every item row are unchanged;
the Unfiled header went 43 / 42.5 / 35 / 34.5 -> equal to the folder header. The disclosure toggle stays 44 px at 390
px; the actions trigger's bisected hit extent is 44 / 44.5 (`hel2078-folder-header-pinned`), so with the pin padding gone
its 44 px expander fills the header row without reaching the first item row (item rows are separate cells, and no first
item target moved or was overlapped: `hel2097-move-picker-hit-areas` and `hel2078-move-picker-pinned` pass). Extra rows
(a failed move's message row, sources, 390 px) keep their inset: top = bottom = 8 px Comfortable, 4 px Compact, before
and after. The rename input and the delete confirm's buttons in the header are 44 px (`hel2078-folder-header-pinned`
touch floor test).

## Rename and delete-confirm header states at 390 px (task 1.5; cycle 3)

Decision: only the RESTING header is the 44 px disclosure row. While the header shows the rename input or the delete
confirm, its 44 px controls keep the density inset around them (DESIGN.md density: row padding is `--density-row-pad-y`;
controls that fill the whole row edge to edge would sit on the next row's border). The padding rule is scoped with
`:not(:has(.dashboard-list__folder-confirm, .dashboard-list__rename-input))`, so both states are unchanged from before.
Measured on sources at 390 px by the guard (row height; gap from the control's bottom to the header row's bottom, which
includes the border half):

| State | Density | Before the change | With the first fix (padding 0 for every state) | Final |
| ----- | ------- | ----------------- | ---------------------------------------------- | ----- |
| rename input | Comfortable | row 61, gap 8.5 | row 45.5, gap 1 | row 61, gap 8.5 |
| rename input | Compact | row 53, gap 4.5 | row 45.5, gap 1 | row 53, gap 4.5 |
| delete confirm | Comfortable | row 136, gap 8.5 | row 120.5, gap 1 | row 136, gap 8.5 |
| delete confirm | Compact | row 128, gap 4.5 | row 120.5, gap 1 | row 128, gap 4.5 |

("Before" equals "Final": the unchanged-CSS values are the final ones, as the guard asserts gap = density inset within 1
px.) The red run of the first fix is `red-run-2.txt`. Final-gate mutation checks below were all run against the FINAL
rules (resting-header rule `:not(:has(...))` with `padding-block: 0 0.5px`, plus the Unfiled rules), each alone and
restored with `git checkout --`:

- M1 padding set back to the density value (rule effectively removed): 4 failed (all 390 px), 10 passed.
- M2 `padding-block: 0` instead of `0 0.5px`: `hel2078-folder-header-pinned` touch-floor, connectors light and dark, 2 failed
  (extent 43.5); the unit test's exact match also fails.
- M3 the rule applied ungated: 4 failed (all 1280 px, desktop header about 29 vs baseline).
- M4 bare `.folder-table__pin` in the gate: both extra-row inset tests failed (`extra row top inset`) and the unit test.
- M5 ungated Unfiled `min-height` removed: 4 failed (1280 px, Unfiled 2 px short).
- M6 gated 44 px restatement removed: 4 failed (390 px, Unfiled 29 vs 45).
- M7 `:not(:has(...))` scoping dropped (rule applies to every header state): the 2 new rename/delete tests failed (delete
  confirm gap 1, rename input gap 1), 12 passed.

Replaces the earlier "Mutation checks" section, which ran against the intermediate `padding-block: 0`.

## Historical: earlier mutation checks (superseded by the final-gate list above)

Kept for the record only. Run against the intermediate rule `padding-block: 0`, NOT the final `0 0.5px` (added afterwards, not re-run); the
evaluator separately confirmed that padding `0` against the final guard loses 0.5 px of trigger extent, which the
neighbour touch-floor spec and the unit test's exact `0 0.5px` match catch.
Sub-pixel note: the 0.5 px depends on the table's offset. Connectors (fractional offset) still measures 44 trigger
extent against 44.5 on sources and pipelines; it clears the 43.75 floor but could sit near the epsilon at another DPR.

- Touch-gate padding rule removed: 4 failed (all 390 px tests, `phone folder header height`), 8 passed; unit test
  "drops the density padding ..." failed.
- Rule applied ungated: 4 failed (all 1280 px tests, `desktop folder header 29 vs baseline` etc.), 8 passed; unit failed.
- Selector unscoped to bare `.folder-table__pin` in the gate (after the `--extra` rule): the two extra-row inset tests
  failed (`extra row top inset`), 10 passed; unit test failed.
- Unfiled rule (both the ungated and the gated restatement) removed: 4 failed, the 1280 tests (`sources Unfiled header
  43 vs folder header 45`, ...), 8 passed (390 px passes: both are 44 px rows there).

## Historical: neighbour geometry specs (cycle-1 CSS)

Superseded by the final run after the rename/delete-confirm fix: 92 passed, 0 failed, 0 flaky (executor), and the
final-gate skeptic's own run (skeptic-final-2.md).

`hel2107-folder-header-heights`, `hel2078-overview-widths`, `hel2078-folder-header-pinned`,
`hel2078-phone-sheet-folders`, `hel2078-move-picker-pinned`, `hel2078-desktop-unchanged`, `hel2106-empty-folder-width`,
`hel2035-resource-folders-layout`, `hel2097-move-picker-hit-areas`, `hel2108-folder-move-error`: 90 passed, 0 failed, 0
flaky in one run (workers 2). The first run with `padding-block: 0` failed the two connectors touch-floor tests above;
no neighbour spec pinned the old 390 px header height, so none was edited.
