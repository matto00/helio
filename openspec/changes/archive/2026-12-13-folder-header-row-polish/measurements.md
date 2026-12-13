# HEL-2107 measurements

Taken in the running app (dev server on 7539, lane DB) by `e2e/hel2107-folder-header-heights.spec.ts`, which logs
`M|...` lines: `getBoundingClientRect().height` of the first folder's `tr.folder-table__header-row` and of the first
item `tr` inside that folder, with one folder holding one item per table. Light and dark are identical in every cell
(8 combos x 3 tables measured; the table lists one value). The ticket's "60 vs 52" matches the 390 px Comfortable
column (61 vs 52.5); at 1280 px the same difference is 45 vs 36.5. Raw red run: `red-run.txt`.

## Cause (probe-confirmed)

The header height is set by the pin padding (`.folder-table__pin`; the PRE-FIX rule was `padding:
var(--folder-pin-pad-y, var(--space-1)) var(--folder-pin-pad-x, var(--space-3))`),
not by an inner control or by the item rows' Move-to action: the sources table set `--folder-pin-pad-y:
var(--density-row-pad-y)` (8 px per side Comfortable) while pipelines and connectors used the 4 px `--space-1` default,
so the headers differ by exactly 2 x 4 = 8 px in Comfortable (observed 8.5, 0.5 from a border) and not in Compact
(`--density-row-pad-y` is 4 px there; observed 0.5). Item rows were not the cause and are unchanged (below).

## Decision

Folder headers follow density. DESIGN.md "Density (HEL-1572)" binds the section overview list tables' row padding to
`--density-row-pad-y` (8 px Comfortable, 4 px Compact); a folder header is a row of those tables. The final
rule is `padding: var(--density-row-pad-y) var(--folder-pin-pad-x, var(--space-3))`: the `--folder-pin-pad-y` hook is
removed (the planned `var(--folder-pin-pad-y, var(--density-row-pad-y))` made `check:tokens` refuse an undefined
property) and the sources override is removed with it (`--folder-pin-pad-x` stays). Standing constraint
C1 holds: nothing overturned it, so no control-height token (`--control-sm` 28 / `--control-md` 32) is involved (the
28 px actions trigger sits inside the padded row either way).

**Stated plainly: the fix GROWS the pipelines and connectors Comfortable headers to the sources height (about
+8 px: 36.5 -> 44.5 at 1280, 52.5 -> 60.5 at 390). It is a density-standard choice, not a fix to "sources is too
tall".** Sources is unchanged, Compact is unchanged on all three. The rejected alternative (a density-invariant 4 px
header on all three) would leave the headers the only rows in these tables that ignore the density setting.

Unfiled: `.mobile-nav-sheet__folder-toggle` has `border: 1px solid transparent`, `.mobile-nav-sheet__folder-title` had
none, so the title's text started 1 px left of the toggle's chevron (both rows start at x=13 and are 44 px tall; chevron
x=26, Unfiled text x=25). The title now takes the same transparent 1 px border.

## Folder header row height (px): before -> after

| Width | Density | sources | pipelines | connectors |
| ----- | ------- | ------- | --------- | ---------- |
| 1280 | Comfortable | 45 -> 45 | 36.5 -> 44.5 | 36.5 -> 44.5 |
| 1280 | Compact | 37 -> 37 | 36.5 -> 36.5 | 36.5 -> 36.5 |
| 390 | Comfortable | 61 -> 61 | 52.5 -> 60.5 | 52.5 -> 60.5 |
| 390 | Compact | 53 -> 53 | 52.5 -> 52.5 | 52.5 -> 52.5 |

Spread across the three tables: Comfortable 8.5 -> 0.5, Compact 0.5 -> 0.5 (guard tolerance 1 px).

## Item row height (px), baseline recorded on main, unchanged after (guard tolerance 1 px)

| Width | Density | sources | pipelines | connectors |
| ----- | ------- | ------- | --------- | ---------- |
| 1280 | Comfortable | 42 | 41.5 | 48.5 |
| 1280 | Compact | 34 | 33.5 | 40.5 |
| 390 | Comfortable | 42 | 52.5 | 49 |
| 390 | Compact | 34 | 44.5 | 41 |

The hardcoded baselines in the spec are compared with a tolerance of at least 1 px (web-font swap reflows about 1 px).

## Phone sheet (390 px, both themes)

| | before | after |
| --- | --- | --- |
| row left, toggle / title | 13 / 13 | 13 / 13 |
| row height, toggle / title | 44 / 44 | 44 / 44 |
| chevron left / Unfiled text left | 26 / 25 (1 px off) | 26 / 26 |

## Side effects

- `e2e/hel2078-desktop-unchanged.spec.ts` pinned the old pipelines and connectors header y (103): the header row is 4 px
  taller above its 28 px controls, so y is now 107 (the sources value); x, width and height are unchanged. Baseline
  updated with a comment. This is the design's named risk, not a regression.
- HEL-2106's 840 px sources phone layout and the overview widths are unchanged: `hel2078-overview-widths`,
  `hel2106-empty-folder-width`, `hel2078-folder-header-pinned`, `hel2078-phone-sheet-folders`,
  `hel2035-resource-folders-layout`, `hel2078-move-picker-pinned` full files passed on 02178edd6 (the final CSS; run
  by the evaluator, 85 passed, 0 failed, 0 flaky, together with the new spec and `hel2078-desktop-unchanged`).

## Mutation checks

With the fix applied, reverting each fix alone:

- main's pin rule restored in full (`padding: var(--folder-pin-pad-y, var(--space-1)) ...` in `FolderedTableBodies.css`
  plus the sources `--folder-pin-pad-y: var(--density-row-pad-y)` override), run on the final code with only that
  mutation: the four Comfortable tests fail (`Error: folder header heights sources=45 pipelines=36.5 connectors=36.5`
  at 1280 light and dark, `sources=61 pipelines=52.5 connectors=52.5` at 390 light and dark); Compact (4) and Unfiled
  (2) pass; 4 failed, 6 passed.
- Restoring only the sources `--folder-pin-pad-y` override is now a no-op: nothing reads `--folder-pin-pad-y` (the
  hook was removed, see Decision), so the guard stays green. A UNIFORM change of the shared pin padding (e.g. all three
  tables back to `--space-1`) keeps the three heights equal, so the e2e guard cannot catch it; only
  `FolderedTableBodies.css.test.ts` pins the shared rule.
- title border removed: both Unfiled tests fail (`Unfiled text starts at the chevron's left edge`, received 1).
