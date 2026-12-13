## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `19d6203be22f60d3581b89d9b4272d3beb6810de` (worktree = main plus the untracked change dir). No servers
started; everything below is from reading the files.

### What I verified (with evidence)

- **Spawn cwd guard:** `assert-cwd.sh` printed `READY ... branch=task/tidy-move-picker-e2e-specs/HEL-2114`.
- **Pinned line citations (D1 "Pinned line" column):** checked every row against `e2e/hel2078-move-picker-pinned.spec.ts`
  (215 lines). G1 79-98, G2 35-67/99, G3 100-102, G4 104-112, G5 113-118, G6 119-120, G7 123-125/146, G8 135-137,
  G9 138-141, G10 143, G11 144, G12 147-148, G13 132-134, G14 150-152, G15 153-155 are all correct. The table lists
  every assertion and side effect in the 390 px test. I found no Pinned guarantee missing from the table.
- **Sheet citations:** `e2e/hel2097-move-picker-sheet.spec.ts` 23-28 (context), 47-50 (theme x table loop), 42-44
  (seed, goto, Folder Raw visible), 55 (opener), 92 (`M|` log), 93-94 (sheet rect in the viewport), 99-106 (names in order,
  with Archive), 108 (h >= 43.5), 109 (w >= group-1 only), 110-111 (0 <= left, right <= 390.5), 117-119 (screenshot),
  125-143 (pick and file, light only, all three tables) are correct. G6's "56-59" is loose: `atRest` waits for the
  *dialog* to be visible, and the line that actually proves the named group resolves is 60 (`toBeFocused` on its Raw
  button). The group is not lost, but the citation should be 60.
- **Helper citations are wrong.** `e2e/support/hel2097MovePicker.ts` has 132 lines at this SHA
  (`git show 19d6203be:e2e/support/hel2097MovePicker.ts | wc -l` -> 132). Design Context "Helper:243-247", G2
  "Helper:261-292" and G5 "Helper:322-332" point past the end of the file. The real locations are `TABLES` 12-16,
  `seedTable` 30-61 (adds Archive at 59) and `tableOpener`/`openTablePicker` 91-101. The *content* claims hold (same
  `TABLES` names, same seed apart from Archive, same opener paths incl. connectors `actions` -> `Move to…`). The table
  is the AC 1 deliverable ("where it is now asserted"), though, so its locations must be right.
- **G8/G9 are weaker in Sheet than the table says.** Pinned asserts each control is inside the *scroller*, i.e. the
  dialog (`b.x >= max(scroller.left, 0)`, `b.right <= min(scroller.right, 390)`). Sheet asserts each control is inside
  the *viewport* (110-111) and that the dialog is inside the viewport (93-94). It does not assert that a control is
  inside the dialog. On the right, `overflowX <= 0` (98) covers it in practice, since scrollWidth counts right overflow.
  On the left nothing does: left overflow does not raise scrollWidth. Today this is equivalent only because
  `shared/motion/BottomSheet.css:9-11` makes the sheet full width (`inset: auto 0 0 0; width: 100%`). If the sheet ever
  gets side insets, Pinned would catch a control hanging past its left edge and Sheet would not. "Covered" overstates it.
- **G4 (moved):** Pinned scrolls the `overflow-x: auto` ancestor of the Folder Raw "Raw folder actions" button. D2
  scrolls the ancestor of the *opener*. Both resolve to the same table scroller (`.source-list-table__scroll`,
  `.pipeline-list-table__scroll`, `.connectors-page__scroll`, the only `overflow-x: auto` wrappers on those pages), so
  that is equivalent. D2's throw-on-no-ancestor is stricter than Pinned's `if (node)`. That is good. Neither Pinned nor
  D2 asserts that the scroll took effect (`scrollLeft > 0`), so G4 is a precondition with no assertion. Coverage is
  unchanged, but see CR3: task 3.2's G4 mutation, as written, cannot go red.
- **G11 (moved):** correct. Sheet 109 is relative to the group width only, and an explicit `>= 43.5` restores Pinned 144.
- **G16 (dark-theme filing removed):** I accept the justification. The filing path (`saved(PUT /folder)` and the
  re-render) has no theme-scoped code, and the dark sheet's rendering stays under Sheet 47-122.
- **Fixture difference not listed:** for `sources`, Sheet's geometry test uses the LONG item name
  (`Sheet:30, 49`), where Pinned used "Spare source". The short-name sources geometry is no longer measured. This is
  harmless: the rows are `width: 100%` and the long name is the harder case. The table records the Archive difference
  (G7) but not this one.
- **Other HEL-2078 guarantees untouched:** `e2e/hel2078-deeplink-pipelines-list.spec.ts:58,112` assert
  `toHaveLength(1)` on the pipeline-list requests at 390 and 1280, so the ticket's named example holds outside Pinned.
- **Dead code after removal:** `THEMES`, `PAGES`, `scrollerBox`, the `evidencePath` import are dead, as D1 says. The
  `Locator` type import also becomes dead (only `scrollerBox` uses it). lint in 3.3 will catch it, so this is a nit.
- **D3 settle soundness.** Cancel's transition is real: `features/dashboards/ui/DashboardList.rows.css:94-110` transitions
  `background-color`, `border-color`, `color` over `--app-transition` (`theme.root.css:68`, `0.16s ease`). The sheet
  rule (`shared/folders/MovePicker.css:39,64-77`) goes from `transparent` at rest to `--app-surface-soft` (light) or
  `--app-surface-strong` (dark) on hover. Options carry no transition (`DashboardList.folders.css:184-198`, global
  `button` rule in `theme.base.css` has none), so the option reads at States 60-62 need no settle. `playwright.config.ts`
  sets no `reducedMotion`, and data-motion is unset in States, so the transition runs. The method is sound:
  `Element.getAnimations()` flushes pending style before returning, so a transition triggered by the hover change is
  listed even if no frame has rendered. The `:hover` poll closes the input-to-hover-state gap, as the design's Risks
  section says, and the `.catch` swallows a cancelled transition. A Cancel transition is finite, so `finished` cannot
  hang. The settle also makes the `after-sheet-cancel-*` screenshot show the real at-rest state. HEL-2097's
  `skeptic-final-2.md:100` reported that this screenshot showed the hover fill.
- **D4 will be red before the fix.** At States 90-92 the at-rest read follows `mouse.move(5, 5)` by one `evaluate`
  round trip (the disabled read). Either the transition is running (alpha well above 0 within the first tens of ms of
  a 160 ms `ease`), or no style recalc has happened yet, in which case `getComputedStyle` starts it at progress 0 and
  returns the hover fill. Both differ from `cancelRest.bg` (`rgba(0, 0, 0, 0)`, read at 72 on a never-hovered Cancel).
  This is independently corroborated: HEL-2097 `skeptic-final-2.md:100` found the logged `cancelAtRest.bg` is
  "still the hover fill". Only a read delayed past 160 ms would be green, which is very unlikely between back-to-back
  evaluates. D4's "stop and report if not red" covers it. After the fix, the mutation is green with
  `--repeat-each 3`, a reasonable stability check.
- **D5 runtime:** sound. Six seeded browser tests are removed, and one `evaluate`, three `expect`s and a ~160 ms settle
  are added. 400 ms is replaced.
- **Ticket coverage:** AC1 is the D1 table, AC2 is D3/D4, AC3 is D5. There is no scope drift, and no contract or spec
  delta applies (test-only, `skip_specs`).

### Verdict: REFUTE

The plan is sound. Three things in the D1/tasks artifacts must be corrected before execution, because the AC 1
deliverable is this table and AC 2/coverage proofs depend on 3.2.

### Change Requests

1. **Fix the Helper citations in design.md** (Context paragraph and D1 rows G2, G5). `Helper:243-247` -> `12-16`
   (`TABLES`), `Helper:261-292` -> `30-61` (`seedTable`, Archive at 59), `Helper:322-332` -> `91-101`
   (`tableOpener` / `openTablePicker`). Also tighten G6 to cite `Sheet:60` (Raw focused inside the named group), not
   56-59. Add a note under G7 or G1 that the sources cell's moving item is the LONG name in Sheet (`Sheet:30, 49`), not
   "Spare source", so the table lists every fixture difference, as it already does for Archive.
2. **G8/G9 are only partially covered. Either move them or re-label them.** Sheet never asserts a control is inside the
   dialog's left edge (Pinned 135-137). It holds today only because `BottomSheet.css:9-11` is full width. Preferred fix:
   add `b.left >= m.rect.left - 0.5` and `b.right <= m.rect.right + 0.5` to the Sheet button loop (110-111), and mark
   G8/G9 **Moved** in D1 and in task 2.3. They are two `expect`s in an existing loop with no runtime cost. The
   alternative is to keep "Covered" with an explicit, recorded justification that the full-width sheet makes viewport
   and dialog edges identical. The first option is what "coverage unchanged" literally requires.
3. **Make task 3.2's G4 mutation able to go red.** As written ("drop the scroll and confirm the precondition throws
   path"), dropping the scroll triggers no throw and fails no assertion, because G4 has no assertion. Specify:
   (a) the throw path is proven by walking from an element with no `overflow-x: auto` ancestor (e.g. temporarily start
   the walk at the dialog/`body`) and seeing the test fail with the "no overflow-x: auto ancestor" error. (b) Assert the
   scroll took effect (`scrollLeft > 0` read back from the same node after setting it), with the mutation "remove the
   scroll" -> red. HEL-2097's `red-probe.md` reports pipelines 700 px and connectors 880 px wide tables at 390 px, and
   sources was off-screen at 390, so all three should overflow. If any cell does not overflow, record it in the design
   and do not assert there. G11's mutation (raise the floor or narrow a bound) is fine as written.

### Non-blocking notes

- After the 390 px removal, `seed` in Pinned is called only with `"sources"`. Its pipelines and connectors branches
  become dead in practice. Either narrow it or reuse Helper's `seedTable`. The 1280 px inset test does not care about
  an extra Archive folder. Optional.
- The `Locator` type import in Pinned becomes dead along with `scrollerBox`. Add it to D1's dead-code list so lint does
  not have to find it.
- D3: doing the `:hover` poll and the `getAnimations()` await in one `evaluate` per poll iteration is not required.
  Two calls are correct because the hover state persists between them. The design's wording "the transition has
  started" when `:hover` flips is slightly loose (it starts at the next style flush, which `getAnimations()` forces),
  but the method is right.
