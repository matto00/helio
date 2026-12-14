## Context

HEL-2107 (`openspec/changes/archive/2026-12-13-folder-header-row-polish`) set the shared pin rule in
`frontend/src/features/folders/ui/FolderedTableBodies.css`:
`.folder-table__pin { padding: var(--density-row-pad-y) var(--folder-pin-pad-x, var(--space-3)); }`.
Under the touch gate `DashboardList.folders.css` gives `.dashboard-list__folder-toggle` and
`.dashboard-list__folder-static-title` `min-height: 44px` (HEL-2078: the disclosure is a full-width labelled row, so it
grows the box rather than taking an expander). The header is therefore 44 + 2 x 8 = 60 px in Comfortable and
44 + 2 x 4 = 52 px in Compact at 390 px (HEL-2107 measured 60.5 / 52.5). Item rows at 390 px are 42-52.5 px Comfortable,
34-44.5 px Compact (HEL-2107 baselines); the phone sheet's folder rows are 44 px.

The overview Unfiled header (`FolderedTableBodies.tsx`, `<h3 class="dashboard-list__folder-static-title">` inside the
same pin, no actions menu) is reported 2 px shorter than a folder header. Hypothesis from reading the code, not yet
measured: above the gate the folder header's tallest child is the 28 px (`--control-sm`) actions trigger, while the
static title is text-sm line-height plus `--space-1` padding (about 26 px); under the gate both children are 44 px, so
the difference may exist only above the gate. `.dashboard-list__folder-static-title` is ALSO used by the dashboards side
list (`DashboardList`), which this change must not alter.

## Goals / Non-Goals

**Goals:** a DESIGN.md-grounded phone folder header height that keeps the 44 px disclosure target; Unfiled header =
folder header on the three overview tables at every width/density/theme; before/after measurements (390 and 1280 px,
light and dark, Comfortable and Compact, three tables, folder + Unfiled + item rows); the HEL-2107 guard extended, red
first, mutation-checked.

**Non-Goals:** item row heights; overview table widths (HEL-2078; `hel2078-overview-widths.spec.ts:162` is a candidate
flake and is not touched); the phone sheet (`MobileNavSheetFolders.css`); the dashboards side list; desktop folder
header height (unchanged unless the Unfiled measurement shows the folder header, not the Unfiled header, is the outlier).

## Decisions

1. **Measure first.** Before any CSS change, measure on unchanged code in the running app (lane DB, this worktree's dev
   server) with `getBoundingClientRect`: for each of sources/pipelines/connectors, at 1280 and 390 px, light and dark,
   Comfortable and Compact: the folder header row, its pin, its disclosure toggle and actions trigger, the Unfiled
   header row and its static title, and the first item row. Record in `measurements.md` (before table), and name the
   box that sets the Unfiled header's height. `.concertino/laws/systematic-debugging`: the Unfiled fix waits on that
   probe.
2. **Phone header height: 44 px, the disclosure row itself (both densities).** Basis, DESIGN.md:
   - "The 44px touch floor" (Control metrics): full-width list/menu rows "grow the box" to 44 px, and "A 44px row is
     the phone idiom and height there is legibility, not just target area". The folder disclosure is exactly such a row
     (HEL-2078), so under the gate it already IS a 44 px row; padding around it adds height but no target area.
   - The load-bearing citation is the "44px row is the phone idiom" clause above. "Density (HEL-1572)" ("touch layouts
     keep the 44px minimum") only states a floor; it does not forbid density padding above it (item rows under the gate
     still change with density), so it is supporting context, not the basis.
   Rule: inside the existing touch gate (`@media (max-width: 768px), (pointer: coarse)`, DESIGN.md "Gate on the input
   device, not the viewport"), the HEADER pin only gets vertical padding 0, in `FolderedTableBodies.css`. (As shipped,
   measurement overturned the plain 0 under C1: the rule is `padding-block: 0 0.5px`, half the 1 px collapsed row
   border, and the phone header measures 45 to 45.5 px; see `measurements.md`.) The selector
   names the header pin explicitly: `.folder-table__header-row .folder-table__pin` (equivalently
   `.folder-table__pin:not(.folder-table__pin--extra)`), never bare `.folder-table__pin`, because the extra rows
   (`folder-table__pin folder-table__pin--extra`: folder-level error, an item's Move to picker, a failed-move message)
   also carry `.folder-table__pin`, and a bare selector in a touch block placed after the `--extra` rule would silently
   zero their `--folder-pin-extra-pad-top/-bottom` insets (the sources table's density inset included). Extra-row
   insets are unchanged under the gate; horizontal inset unchanged everywhere (`padding-block: 0` only). Expected:
   44 px header at 390 px in both densities (60.5 -> 44 Comfortable, 52.5 -> 44 Compact); 1280 px fine-pointer
   unchanged (44.5 / 36.5). The 44 px sits inside the item-row range at 390 px and equals the phone sheet's folder rows.
   With pin padding 0 the actions trigger's 44 px `::after` expander reaches the header row's top/bottom edges; the
   after-measurements record that it does not overlap the first item row's targets.
   Rejected: (a) keep 60.5 (status quo): the header is the tallest row in the table and taller than the same folder's
   sheet row, with 16 px of padding that adds height but no target area; (b) density-scaled padding under the gate
   (e.g. 4 px / 0 px): yields 52 / 44, still above most item rows, and the phone-idiom clause describes a 44 px row,
   not 44 px plus padding; (c) shrinking the disclosure below 44 px with an expander: DESIGN.md and HEL-2078 chose the
   grown box for this full-width labelled row so its hit region cannot overlap the rows beneath it.
   The rename input and the delete confirm's buttons shown in the header while renaming/deleting are 44 px under the
   gate (`DashboardList.folders.css`). As shipped (final-gate round 1 finding), those header states KEEP the density
   inset (the zero-padding rule is scoped with `:not(:has(.dashboard-list__folder-confirm,
   .dashboard-list__rename-input))`), so they measure 61/53 px (rename) and 136/128 px (delete confirm) at 390 px; see
   measurements.md "Rename and delete-confirm header states at 390 px".
3. **Unfiled = folder header.** Scoped to the overview tables (a selector under `.folder-table__pin`, never the bare
   `.dashboard-list__folder-static-title`, which the dashboards side list shares). If the measurement confirms the
   hypothesis (folder header height above the gate set by the 28 px actions trigger), the Unfiled static title in the
   pin takes `min-height: var(--control-sm)` (DESIGN.md Control metrics token; the same height the folder header's
   tallest child has), so the Unfiled header grows to the folder header's height; the folder header is unchanged. If
   the measured cause differs, `measurements.md` records it and the fix matches the measured box with an existing
   token, never a magic offset. Under the gate both are 44 px rows (Decision 2), so they match. Specificity hazard: an
   ungated `.folder-table__pin .dashboard-list__folder-static-title { min-height: var(--control-sm) }` (0,2,0) beats
   the gated `.dashboard-list__folder-static-title { min-height: 44px }` (0,1,0) in `DashboardList.folders.css`, and
   would drop the phone Unfiled header to 28 px. So the Unfiled rule lives outside the touch gate (e.g.
   `@media not ((max-width: 768px) or (pointer: coarse))`) or the 44 px is restated inside the gate at equal
   specificity; the 390 px Unfiled = folder assertion catches either mistake.
4. **Guard.** Extend `e2e/hel2107-folder-header-heights.spec.ts` (stay under ~400 lines; split into a second spec file
   with a shared support module if it would grow past it), per-test users as today (120/min limit):
   - seed so each table also shows the Unfiled group (an unfiled item; the current seed already leaves one unfiled item
     per table: verify);
   - all 8 width x density x theme tests: Unfiled header row height (`tbody[aria-label='Unfiled']
     tr.folder-table__header-row`; the aria-label is exactly "Unfiled", the current `measureRows` only queries
     `^='Folder'`) = the folder header row height within 1 px;
   - extra-row inset kept under the gate: a CSS unit assertion in `FolderedTableBodies.css.test.ts` that the touch-gated
     padding rule's selector targets the header pin only (does not match `.folder-table__pin--extra`), plus, at 390 px,
     an e2e measurement of one extra row's inset (an item's Move to picker row, or the folder move-error row as HEL-2108
     seeds it) equal to its pre-change value; confirm `findRuleBody(css, ".folder-table__pin")` in that unit test still
     returns the base rule once a second pin-bearing rule exists (no vacuous pass/fail);
   - 390 px tests: folder header row = 44 within 1 px, and the disclosure toggle's height >= 44 - 0.25 (the touch
     target kept);
   - 1280 px tests: folder header row = the pre-change heights recorded in `measurements.md` within 1 px (so the
     touch-gate rule cannot leak to desktop);
   - item-row baselines kept as they are.
   Run red on unchanged CSS and commit the red run as `.txt` before any CSS change. Expected red: 390 px header = 44
   (all four 390 tests) and Unfiled = folder (wherever the Unfiled measurement shows a gap). Mutation checks on the
   final code, each alone: remove the touch-gate padding rule (390 tests fail); apply it ungated (1280 desktop
   baseline fails); unscope the selector to bare `.folder-table__pin` placed after the `--extra` rule (the extra-row
   unit assertion and the 390 px extra-row inset check fail); remove the Unfiled rule (Unfiled assertion fails). Record
   in `measurements.md`.
   Update `FolderedTableBodies.css.test.ts` (or the nearest CSS unit test pinning the pin rule) if it pins the pin
   padding, and any neighbour geometry spec that pinned the old 390 px header height, with a comment naming HEL-2127.

## Risks / Trade-offs

- [Neighbour geometry specs pin the 390 px header (y offsets of rows below it, sticky pin geometry)] -> run
  `hel2078-overview-widths`, `hel2078-folder-header-pinned`, `hel2078-phone-sheet-folders`, `hel2078-move-picker-pinned`,
  `hel2078-desktop-unchanged`, `hel2106-empty-folder-width`, `hel2035-resource-folders-layout`,
  `hel2097-move-picker-hit-areas` and the HEL-2108 move-error spec before and after, full files; widths must not
  change. A spec that pinned the old height is updated with a HEL-2127 comment, not loosened.
- [`pointer: coarse` at desktop widths (iPad landscape) also gets the 44 px header] -> intended: the gate is the
  DESIGN.md tap-target gate and the disclosure there is already 44 px.
- [The 0.5 px sub-pixel offsets HEL-2107 saw] -> 1 px tolerances, as HEL-2107.

## Planner Notes

- Self-approved: CSS-only, no new tokens, no API/schema change; the height decision rests on DESIGN.md "The 44px touch
  floor" ("A 44px row is the phone idiom"), with "Density (HEL-1572)" as supporting context only (cited above), so it
  is not left open as a product call. For the 2.2a unit assertion, extract the touch block (e.g. `findMediaBlock`) or
  match the full header-row selector; a bare `findRuleBody(css, ".folder-table__pin")` returns the first match only.
