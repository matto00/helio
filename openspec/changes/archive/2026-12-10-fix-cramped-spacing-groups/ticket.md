# HEL-2034: Fix cramped spacing around shaded items, labels and button groups

## Description

Across the app, shaded items and labels sit too close to their neighbours. Highlighted rows touch lines, labels touch
fields, and button groups have uneven sizes. The owner has seen the same pattern in several places. The dashboard
appearance popover is being fixed on the redesign branch (HEL-2030).

## Examples from the owner

1. **Pipeline steps list:** the lane label "Lane 1 · from 1 Cast type" and the selected step's shaded row crowd the
   drawn lane line on the left. They need clear space between the line, the label and the shading.
2. **Schema editor:** the "Save schema" button and the "Prev / Page 1 / Next" pager have different heights and sit with
   uneven spacing.
3. **Panel icon buttons** (refresh, fullscreen, ⋮): make them all exactly the same size.
4. **Add data source modal:**
   * "Source name" and "Source type" labels butt against the field above.
   * "Declare the fields for your dataset." touches the type chips.
   * The field table's action column sits misaligned with the row.
5. **SQL source form:**
   * The read-only role note runs straight into the "Query" label.
   * The Infer / Test / Create buttons are not aligned to the form's edges.
6. **Source type chips:** the "Ingestion method" label touches the chip row above it.

## What changes

Audit these spots and their siblings using the same patterns: shaded or selected rows, section labels and helper text,
and button groups. Apply DESIGN.md's spacing scale:

* consistent label-to-field and section gaps
* inset for shaded rows so they never touch adjacent rules or lines
* matching heights for buttons in one group

## Acceptance criteria

- [ ] Each example above is fixed, with before and after screenshots in light and dark.
- [ ] Shaded or selected rows on the pipeline steps list keep a visible gap from the lane line and the lane label at
      every step depth.
- [ ] Every button in one row or group has the same height. Icon buttons in a panel header share one size.
- [ ] Form labels, helper text and fields in the source creation modal follow one spacing rule (DESIGN.md tokens, no
      one-off pixel values).
- [ ] Other places found using the same patterns are fixed or listed on the PR.

## Folded-in scope: HEL-2050 (owner triage 2026-12-10)

- [ ] The add-source modal's SQL tab fields have even token spacing that matches the rest of the add-source form (no
      0 px host → port or role hint → query gap).
- [ ] The TLS toggle and its warning keep HEL-2010's 8 / 8 px spacing.
- [ ] Checked in the running app in both themes, at desktop and phone widths, against DESIGN.md.
- [ ] `e2e/hel2010-source-warning-spacing.spec.ts`: only its SQL-tab 0 px assertions change, to the new gap.

## Folded-in scope: HEL-2064 (owner ruling 2026-12-11, fix-spec-here on the CI blocker)

- [x] `e2e/hel2028-panel-groups.spec.ts` measures the live grid (the one containing `article.story-card`), never the
      outgoing crossfade skeleton grid, at :34 and every other `.react-grid-layout` `.first()` in the hel2028 specs.
- [x] The spec passes on 10 repeated runs with 2 workers.
- [x] Test-only: no product code changes for this scope.

## Listed on the PR, not fixed (owner triage 2026-12-10: standalone)

- HEL-2054 (ConfirmInline row wraps labels at 390 px)
- HEL-2051 (/sources list at 390 px: paging badge overflow, cramped headers)
