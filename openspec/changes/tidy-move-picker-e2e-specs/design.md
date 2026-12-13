## Context

Line numbers below are at main `19d6203be`. "Pinned" = `e2e/hel2078-move-picker-pinned.spec.ts`; "Sheet" =
`e2e/hel2097-move-picker-sheet.spec.ts`; "States" = `e2e/hel2097-move-picker-sheet-states.spec.ts`; "Helper" =
`e2e/support/hel2097MovePicker.ts`.

Pinned:79-159 runs one test per (theme light/dark) x (table sources/pipelines/connectors) at 390x844, `isMobile`,
`hasTouch`, DSF 2. Sheet:23-28 uses the same context, and Sheet:47-122 runs its geometry test over the same
theme x table matrix (Helper:12-16 is the same `TABLES` list and moving names as Pinned:23-27). Pinned:161-215
(the 1280 px density half) is a separate guarantee and stays.

## Decisions

### D1. Guarantee table for the 390 px test (Pinned:79-159)

| # | Pinned assertion / behaviour | Pinned line | Covered at | Action |
|---|---|---|---|---|
| G1 | Context: 390x844, isMobile, hasTouch, DSF 2; light and dark; all three tables | 79-98 | Sheet:23-28, 47-50 | Covered (fixture difference: the sources cell moves the LONG name, Sheet:30, 49, not "Spare source"; the harder case, rows are full width) |
| G2 | Seed: one filed item in Raw, folders Raw/Finance/Q1, moving item unfiled | 35-67, 99 | Helper:30-61 (adds Archive at 59) via Sheet:42 | Covered |
| G3 | Page loads and Folder Raw rowgroup visible | 100-102 | Sheet:43-44 | Covered |
| G4 | Table scrolled sideways to its end before opening (phone user reaching the actions) | 104-112 | none | **Moved** into Sheet geometry test before `openTablePicker` |
| G5 | Opener: `Move <item>` button, or connectors `<item> actions` then menuitem `Move to…` | 113-118 | Helper:91-101 via Sheet:55 | Covered |
| G6 | Group `Move <item> to folder` visible | 119-120 | Sheet:60 (Raw, found inside the named group, is focused) and every option read through it | Covered |
| G7 | Exactly the folder options then Unfiled then Cancel, in order | 123-125, 146 | Sheet:99-106 (`Raw, Finance, Q1, Archive, Unfiled, Cancel`) | Covered (fixture adds Archive) |
| G8 | Each control's left edge >= scroller left and >= 0. The scroller is the group's nearest computed `overflow-x: auto` ancestor, which in the sheet is `.ui-modal__body` (`Modal.tsx:280`, `Modal.css:195`), not the dialog (Pinned:13-14's wording is wrong) | 135-137 | Sheet:110 (>= 0) only; Sheet never measures the scroller | **Moved**: Sheet measures the scroller with Pinned's walk and asserts `b.left >= scroller.left - 0.5` |
| G9 | Each control's right edge <= scroller right and <= 390 | 138-141 | Sheet:111 (<= 390.5) only | **Moved**: assert `b.right <= scroller.right + 0.5` against the same scroller |
| G10 | Each control height >= 43.5 | 143 | Sheet:108 | Covered |
| G11 | Each control width >= 43.5 | 144 | Sheet:109 asserts width >= group width - 1 only; no absolute floor | **Moved**: add an explicit `>= 43.5` width check to the Sheet loop |
| G12 | Screenshot `HEL-2078/...-390.png` | 147-148 | Sheet:117-119 (HEL-2097 screenshots) | Evidence only, not a guarantee; dropped |
| G13 | `M\|...` measurement log | 132-134 | Sheet:92 | Evidence only; dropped |
| G14 | Picking Finance sends the `PUT .../folder` and saves | 150-152 | Sheet:125-134 (all three tables) | Covered |
| G15 | The item then shows in Folder Finance | 153-155 | Sheet:136-137 | Covered |
| G16 | G14-G15 in the dark theme too | 79 x 150-155 | Sheet:125-143 runs light only | Removed as redundant: the filing request and the re-render do not depend on the theme (no theme-scoped code on the move path); the dark sheet's rendering stays covered by Sheet:47-122 |

HEL-2078's other guarantees live in other files and are untouched: the deep-link exactly-one pipeline-list request
(`e2e/hel2078-deeplink-pipelines-list.spec.ts`), the pinned folder header, the desktop-unchanged checks, the overview
widths and the phone sheet folders.

After removal, Pinned keeps only its 1280 px density half; `THEMES`, `PAGES`, `scrollerBox`, the `evidencePath`
import, the `Locator` type import and the 390 px header text are dead and go, and the header comment is rewritten to
point at Sheet for the 390 px picker. Pinned's own `seed` (whose pipelines and connectors branches become dead) is
replaced by Helper's `seedTable(page, "sources", "Spare source")`; the extra Archive folder does not affect the 1280 px
inset or option-height reads (they measure the Spare source row's group only).

### D2. G4, G8, G9 and G11 placement

G4 goes into Sheet's geometry test (Sheet:50-120) immediately before `openTablePicker`: scroll the opener's nearest
`overflow-x: auto` ancestor to `scrollWidth`, as Pinned:108-112 did, so every in-view assertion of that test is taken
after the sideways scroll on all six theme x table cells. The scroll evaluate returns the scroller's `scrollLeft` read
back after setting it, and the test asserts it is `> 0`, so the precondition is asserted, not assumed (the seeded
tables are foldered, and the foldered tables carry a wide `min-width`, e.g. `SourceListTable.css:31-35`'s 840 px, so all
three overflow at 390 px; if a cell does not overflow, the executor records it here
and skips that assertion for that cell only). If the opener has no such ancestor the evaluate throws
`no overflow-x: auto ancestor` (the precondition must not silently no-op), unlike Pinned's `if (node)`. For G8/G9,
Sheet's existing `sheet.evaluate` (Sheet:61-91) also measures the group's scroller with Pinned's walk (start at the
group's `parentElement`, climb to the first computed `overflow-x: auto`, throw on none) and returns its `left`/`right`.
G8, G9 and G11 are three more `expect`s in the existing button loop: `b.left >= scroller.left - 0.5`,
`b.right <= scroller.right + 0.5`, `b.w >= 43.5`; the viewport checks (Sheet:110-111) stay. The `M|` log line
(Sheet:92) also carries `scroller.left`/`scroller.right`, so each control's inset inside the scroller (about 12 px,
`--space-3`, `BottomSheet.css:55-57`) is recorded evidence and the G8/G9 mutations (tasks 3.2 (c)) are derived from
it rather than a fixed 1 px. The group is found under
the dialog in Sheet where Pinned found it under `main`: locator scope only, no guarantee is lost. The Pinned header
rewrite must not carry forward the "scroller is the dialog's own" sentence. None adds a browser test.

### D3. Settling Cancel's colours (States:71-98)

Cancel's base rule transitions its colours over `--app-transition` (0.16 s, `theme.root.css:68`). States:90-92 reads
Cancel's computed style right after `page.mouse.move(5, 5)`, while the hover-out transition runs; States:75 hides the
same problem on hover behind a fixed 400 ms wait.

Add `settled(locator, hovered)` to Helper: `expect.poll` until `el.matches(":hover") === hovered` (the hover state
has actually changed, so the transition has started), then await every `el.getAnimations()` animation's `finished`
(rejections swallowed, like `atRest`). Use it before all three Cancel reads: before the baseline `cancelRest` read (States:72) with `false`, after
`cancel.hover()` (replacing `waitForTimeout(400)`) with `true`, and after the second `page.mouse.move(5, 5)` with
`false`. Transitions stay
enabled: the hover read must measure the real hovered fill, and disabling transitions would change what States tests.

### D4. Proof (AC 2)

Temporary mutation, never committed: after States:92 add
`expect(cancelAtRest.bg, "at-rest Cancel background").toBe(cancelRest.bg)`. Run the full States file with the
mutation against the unchanged read (expect red: mid-transition colour), commit that output as `red-run.txt` in the
change dir before editing States, then apply D3 and run again with the mutation (green, run with `--repeat-each 3`),
then remove the mutation. If the mutation does not go red before the fix, stop and report (the premise would be wrong)
rather than proceed.

### D5. Runtime (AC 3)

Before any edit, run Pinned + Sheet + States together (Playwright 2 workers, same machine, lane DB) and record each
file's summed test durations and wall time from the reporter; repeat after. The 390 px removal drops six seeded tests;
G4/G11 add one `evaluate` and one `expect` per cell; D3 replaces 400 ms with a ~0.16 s settle. After must not exceed
before.

## Risks

- A scroll before `openTablePicker` could perturb the sheet test's focus assertion (Sheet:60): the opener click
  re-scrolls it into view anyway, so none is expected; if it does, that is a finding to report, not to paper over.
- Hover state can lag `mouse.move` by a frame; the `:hover` poll in D3 is what closes that, not the animations await
  alone (an empty `getAnimations()` before the state flips would return at once).
