## Standing Constraints

- [C1] Every pre-existing invisible state the new cell surfaces is fixed in this PR (design D6); never narrow, exclude or move the cell to avoid a finding.

## 1. Measure

- [x] 1.1 For a fresh guard user, step the viewport from 769 to 1440 px (D1) recording phone shell, `data-live-layout`, the `.spine-body__spine` content-box inline size and the compact signal (`.spine-row__select` display `grid`); write `measurements.md` in this change with every compact interval, the three-column switch, the probe method and the chosen width with its margins. Verify: the file states each interval's edges and the content-box width at each edge.

## 2. Red first, then the toggle fix

- [x] 2.1 Add the width entry with `compactSpine: true` (D2), the compact/target assertions (D3) and the part spec file (D4; or, if D2's 1100 alternative is taken, say so and skip the new file); confirm the trigger of an unselected spine row is stamped and covered. Verify: the part lists two tests for the new cell (`--list`).
- [x] 2.2 Before touching app CSS (C12): run the new part file unmutated in both themes; save the failing output (the Output toggle) as `toggle-red-run.txt` in this change and commit it together with the guard code. Verify: fails on `.live-output__toggle` (and list any other failure; each is handled under D6/C1).
- [x] 2.3 Fix the `.live-output__toggle` hover (D6) and any further pre-existing failure in this cell's own surfaces; record the backdrop and rung per theme in `measurements.md`. Verify: the new part file passes unmutated in both themes.
- [x] 2.4 Only after 2.3: with only the toggle hover fix removed (uncommitted), run the new part file; save as `toggle-mutation-run.txt`. Verify: fails on the toggle and nothing else.
- [x] 2.5 Only after 2.3: with only HEL-2099's spine-trigger hunk reverted (uncommitted), run the new part file in both themes; save as `red-run.txt` and commit it. Verify: fails on the HEL-2099 trigger (naming it and its ratio) and nothing else.
- [x] 2.6 With the cell's viewport forced to a measured non-compact desktop width (uncommitted mutation), run once; save as `layout-mutation-run.txt`. Verify: fails naming the content-box width.

## 3. Green and cost

- [x] 3.1 Run the new part file on the unmutated branch, both themes; save `green-run.txt`. Verify: 2 passed.
- [x] 3.2 Re-run `state-surface-contrast-guard-narrow-1100-768.spec.ts` and `-narrow-390.spec.ts` once; record pass in `green-run.txt`. Verify: all passed.
- [x] 3.3 Record the cells' measured runtime, the shard-weights median and the leg effect (or, under D2's 1100 alternative, the 1100-768 part's growth) in `measurements.md`. Verify: numbers present.
- [x] 3.4 Update the narrow support file's header comment (POPULATION and the `NarrowWidth` matrix description, including the `compactSpine` flag) to name the new width. Verify: lint, typecheck and format pass on changed files.
