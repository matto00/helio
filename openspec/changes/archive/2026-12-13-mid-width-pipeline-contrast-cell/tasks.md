## Standing Constraints

- [C1] Every pre-existing invisible state the new cell surfaces is fixed in this PR if small and inside pipeline detail's own stylesheets, else reported for follow-up triage (design D6); never narrow, exclude or move the cell to avoid a finding.

## 1. Measure

- [x] 1.1 Re-measure 1040..1300 px per design D1 (temporary uncommitted probe spec, deleted afterwards); write `measurements.md` in this change with the table, both edges of the regular+disclosure band, the three-column switch, the probe method and the chosen width with its margins. Verify: the file states the band edges, the content-box width at each edge and the chosen width's margins.

## 2. Guard cell and red evidence

- [x] 2.1 Add the `NARROW_WIDTHS` entry with `disclosureSpine: true` and the second-step seed (D2), the layout/target assertions (D3) and the part spec file (D4); update the narrow support file's header (POPULATION and the cell count). Verify: `npx playwright test <new part> --list` shows two tests.
- [x] 2.2 Run the new part unmutated, both themes. If it fails, follow design D6 (save `finding-red-run.txt`, commit with the guard, fix or report). Verify: outcome recorded.
- [x] 2.3 Red (D5), taken on the FINAL cell code (the open pass of 2.3b already built): with only the `.live-output__toggle:hover` block removed (uncommitted), run the new part; save `red-run.txt`; restore the file. Verify: both themes fail naming `live-output__toggle`, nothing else.
- [x] 2.3b Add the expanded-disclosure pass (design D3b) and its handle/toggle coverage assertions (if not already part of 2.1). Open-state red (D5): with only the disclosure pane handle's hover neutralised (uncommitted), run the new part; save `open-red-run.txt`; restore. Verify: fails in the `:output-open` view naming the handle.
- [x] 2.4 Commit the guard code (with `open-red-run.txt`) with `red-run.txt` (and any D6 evidence).
- [x] 2.5 Layout mutation (D5): with the entry's width forced to a measured compact or three-column width (uncommitted), run once; save `layout-mutation-run.txt`; restore. Verify: fails naming the content-box width and layout value.

## 3. Green and cost

- [x] 3.1 Run the new part unmutated, both themes; save `green-run.txt`. Verify: 2 passed.
- [x] 3.2 Re-run `state-surface-contrast-guard-narrow-1000.spec.ts` and `state-surface-contrast-guard-narrow-1100-768.spec.ts` once; append to `green-run.txt`. Verify: all passed.
- [x] 3.3 Record the cells' measured runtime (wall and summed), the shard-weights median and the leg effect in `measurements.md`. Verify: numbers present and each cell within the D3b budget (~30 s locally), or the excess explained with a reduction attempted.
- [x] 3.4 Lint, typecheck and format pass on changed files; no file created or grown past ~400 lines.
