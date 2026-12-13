## Context

See proposal.md (Why). The folder header row is one shared component across the three overview tables
(`frontend/src/features/folders/ui/FolderedTableBodies.css`: `.folder-table__header-row`, `.folder-table__pin`). The pin
padding defaults to `--space-1` / `--space-3`; the sources table overrides it on its scroll wrapper
(`SourceListTable.css`: `--folder-pin-pad-y: var(--density-row-pad-y)`, `--folder-pin-pad-x: var(--space-2)`) so the
header kept the look it had before HEL-2078 pinned it. `--density-row-pad-y` differs by density, so the sources header
height also moves with density while the others may not.

The phone sheet (`frontend/src/shared/chrome/MobileNavSheetFolders.css`) styles `.mobile-nav-sheet__folder-toggle`
(a button with `border: 1px solid transparent`) and `.mobile-nav-sheet__folder-title` (the Unfiled heading, no border)
with otherwise shared rules. A 1 px border on one and not the other is a candidate cause of the ~1 px offset.

Both causes above are hypotheses from reading the code. The driver also suggested the 60 px may come from the source
rows' Move-to action height rather than the header. None is confirmed until measured in the running app
(`.concertino/laws/systematic-debugging`: no fix without a probe-confirmed root cause).

## Goals / Non-Goals

**Goals:** one folder header height across the three tables per width/density; Unfiled title in line with the folder
rows; before/after measurements recorded; a red-first geometry e2e guard.

**Non-Goals:** the sources 840 px phone width with folders (HEL-2106) and the overview table widths (HEL-2078); item
row heights (unless the measurement names them as the cause); the move-error row (HEL-2108).

## Decisions

1. **Measure before choosing a fix.** The executor measures, in the running app, with `getBoundingClientRect` on
   `.folder-table__header-row` and on its children (pin, disclosure button, name, count, actions trigger), at 1280 and
   390 px, light and dark, Comfortable and Compact, for all three tables; and the phone-sheet Unfiled title vs a folder
   toggle and its chevron. Results go in `measurements.md` in this change (before and after tables). The
   measurement names which box sets the header height (pin padding, an inner control's height, or the row's cells).
2. **Which height is right: folder headers follow density.** DESIGN.md "Density (HEL-1572)" binds the section
   overview list tables' row padding to `--density-row-pad-y` (8 px Comfortable, `theme.root.css`; 4 px Compact,
   `theme.appearance.css`). A folder header is a row of those tables, so its vertical pin padding follows the same token
   on all three tables. FINAL rule as implemented: `padding: var(--density-row-pad-y) var(--folder-pin-pad-x,
   var(--space-3))` (the pre-fix rule was `var(--folder-pin-pad-y, var(--space-1))`). The `--folder-pin-pad-y` hook was
   planned as `var(--folder-pin-pad-y, var(--density-row-pad-y))` but removed, because `check:tokens` refuses a
   `var()` of a property nothing defines; the sources table's `--folder-pin-pad-y` override is removed with it (its `--folder-pin-pad-x: var(--space-2)` stays: it aligns the header with the sources cells'
   horizontal inset, HEL-2078). Expected effect, to be confirmed by measurement: pipelines and connectors headers grow
   to the sources height in Comfortable (about 52 -> 60 px), Compact is unchanged everywhere (4 px either way), and
   sources is unchanged. The rejected alternative, a density-invariant 4 px header on all three (dropping the sources
   override), would leave the headers the only rows in these tables that ignore the density setting. The measurement
   may overturn this only if it shows the height is set by something other than the pin padding (e.g. an inner
   control, or the driver's Move-to hypothesis); in that case `measurements.md` records the measured cause, the
   DESIGN.md density paragraph and the control-height token (`--control-sm` 28 px / `--control-md` 32 px) the new
   choice rests on. Either way the decision and its citations are recorded in `measurements.md`.
3. **Unfiled alignment.** Give the title the same box model as the toggle (e.g. the same transparent 1 px border, or
   `box-sizing`-equivalent inset) in the shared rule, rather than nudging with a magic offset. Confirmed by
   measurement first.
4. **Guard.** One new e2e spec, `e2e/hel2107-folder-header-heights.spec.ts`, creating its own user (per-test users if
   it needs many requests: the 120/min general limit), asserting: equal header heights (within 1 px) across the three
   tables at 1280 and 390 px, in both densities and both themes (all eight width x density x theme combinations, each
   measured on the same seeded user by switching the theme/density preference between measurements rather than
   re-seeding); that each table's item row height is unchanged against a baseline recorded on main in
   `measurements.md`; and the Unfiled title alignment in the sources section's phone sheet at 390 px. It is run red on
   main's CSS first and the red run committed as `.txt`; the expected red assertions are the Comfortable header
   comparisons and the Unfiled alignment (Compact headers are expected equal on main already, so their assertions
   passing on main is not a broken guard). It stays under ~400 lines and fast (shard weights default to the median).

## Risks / Trade-offs

- [Changing the sources header padding shifts content in HEL-2078/HEL-2106 geometry specs] → run
  `hel2078-overview-widths`, `hel2078-folder-header-pinned`, `hel2078-phone-sheet-folders`, `hel2106-empty-folder-width`,
  `hel2035-resource-folders-layout` before and after; widths must not change.
- [Following density changes the Comfortable folder headers on pipelines and connectors (about 4 px taller per side);
  Compact headers and the sources header are unchanged] → this is the intended fix; record Comfortable and Compact
  before/after for all three tables, and run the neighbour geometry specs (above) to catch any that pinned the old
  pipelines/connectors header height.

## Planner Notes

- Self-approved: CSS-only scope, no new tokens, no API/schema change, spec deltas as ADDED requirements on
  `resource-folders` and `mobile-dashboard-sheet`.
