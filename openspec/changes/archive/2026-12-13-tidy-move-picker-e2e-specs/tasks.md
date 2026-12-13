## Standing Constraints

- [C1] Every moved/added e2e assertion is proven failable by a recorded mutation that went red; a mutation that stays green stops the run and is reported, never recorded as proof.

## 1. Baseline and red

- [x] 1.1 Lane DB `helio_hel2114`, `cd frontend && nice -n 19 npm ci`, servers via start-servers.sh with the lane DATABASE_URL; run Pinned + Sheet + States (2 workers) and record per-file test durations and wall time as the "before" runtime (design D5)
- [x] 1.2 Add the D4 mutation to States, run the full States file against the unchanged read, confirm red, save the output as `red-run.txt` in the change dir and commit it before any other spec edit

## 2. Changes

- [x] 2.1 Helper: add `settled(locator, hovered)` (design D3)
- [x] 2.2 States: use `settled` before the hovered and the at-rest Cancel reads; remove `waitForTimeout(400)`; run with the mutation (`--repeat-each 3`, green), then remove the mutation and record both runs
- [x] 2.3 Sheet: add the sideways scroll before `openTablePicker` with the `scrollLeft > 0` read-back assertion (G4, throwing when no scroller), and the scroller-edge (G8, G9, scroller = the group's nearest `overflow-x: auto` ancestor, `.ui-modal__body`) and 43.5 px width (G11) checks in the button loop (design D2)
- [x] 2.4 Pinned: remove the 390 px describes and dead helpers/imports (`THEMES`, `PAGES`, `scrollerBox`, `FOLDER_KIND`, `SEGMENT`, `Kind`, and the `evidencePath`, `Locator`, `Page`, `file`, `post`, `saved`, `seedFolder`, `seedPipeline`, `seedSource` imports), replace its `seed` with Helper's `seedTable`; rewrite the header comment (design D1)

## 3. Verification

- [x] 3.1 Run Pinned + Sheet + States green; record the "after" runtime and compare with 1.1 (must not grow)
- [x] 3.2 Mutations for the moved checks, recorded, not committed: (a) remove the scroll (set nothing) -> the `scrollLeft > 0` assertion goes red; (b) for EACH of the two walks separately (G4's opener walk and G8/G9's group walk), start it at an element with no `overflow-x: auto` ancestor (e.g. `document.body`) -> the test fails with `no overflow-x: auto ancestor`; if a cell genuinely does not overflow, record which and its `scrollWidth`/`clientWidth` before using design D2's skip clause; (c) G8 and G9 separately: move each bound past the measured inset (the scroller pads by `--space-3`, `BottomSheet.css:55-57`), derived from the logged values, i.e. `b.left >= scroller.left + (minLeftInset + 1)` -> red, and separately `b.right <= scroller.right - (minRightInset + 1)` -> red, where the insets are read from the `M|` log (which must include `scroller.left`/`scroller.right`); (d) G11: raise the floor past the real width (e.g. 1000) -> red. Stop rule: if any of (a)-(d) stays green, stop and report that the moved assertion is not proven failable; do not record it and proceed
- [x] 3.3 eslint, prettier --check and typecheck on the touched e2e files; no file over ~400 lines
