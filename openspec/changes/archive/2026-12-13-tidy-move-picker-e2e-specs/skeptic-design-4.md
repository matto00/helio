## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed cold at HEAD `19d6203be22f60d3581b89d9b4272d3beb6810de` (main; the change dir is the only untracked content).
No servers started. Spawn-cwd guard: `READY`.

### What I verified (with evidence)

**D1 guarantee table, row by row against the files at 19d6203be**

- Every cited line range is accurate. Pinned 79-98, 35-67, 99, 100-102, 104-112, 113-118, 119-120, 123-125/146,
  132-134, 135-137, 138-141, 143, 144, 147-148, 150-152, 153-155 and 13-14. Sheet 23-28, 42-44, 47-50, 55, 60, 92,
  99-106, 108-111, 117-119, 125-143. Helper 30-61 (`seedTable`, Archive at 59) and 91-101 (`tableOpener`/`openTablePicker`).
  States 71-98, 72, 75 and 90-92.
- G1/G2/G3/G5/G7/G10/G14/G15: the "Covered at" location asserts the same thing:
  - The context comes from Sheet's file-level `test.use`.
  - The opener path is the same locators: Pinned 113-118 matches Helper `tableOpener`.
  - The order assertion is at least as strict. Sheet uses `querySelectorAll("button")`, which also counts hidden
    buttons, where Pinned counted by role.
  - Filing is checked with the same `saved(page,"PUT","/folder",...)` and the same `rowgroup "Folder Finance"` → `getByText(moving)` check.
- G6: Sheet asserts no explicit `group` visibility. It does assert focus on a button inside the named group
  (Sheet:60), and it measures every group button at 43.5 px or taller (Sheet:108). A hidden group cannot pass both, so
  this is acceptable.
- G1: the fixture difference (LONG sources name) is disclosed. The short "Spare source" still opens and files at 390 px
  in Sheet:124-143.
- G8/G9 scroller identity: the claim holds. `.ui-modal__body` has `overflow-y: auto` (`frontend/src/shared/ui/Modal.css:195`).
  `overflow-x` is not set, and CSS computes a `visible` `overflow-x` to `auto` when `overflow-y` is not visible. Pinned's
  walk therefore stops at the body, not at the dialog. `MovePicker.css` sets no overflow, only `overflow-wrap`. Pinned:13-14's
  "dialog's own" wording is indeed wrong, as D1 says. The 12 px inset is `--space-3` at
  `frontend/src/shared/motion/BottomSheet.css:55-57`.
- G11: Sheet:109 is relative to the group width only. The explicit 43.5 floor is a real addition.
- G16: removal is sound. The option and Cancel hover rules are the only theme-scoped CSS on this path
  (`MovePicker.css` dark variants are hover backgrounds). Filing has no theme branch.
- G4: Pinned's original scroll was `if (node)`, so it silently no-opped and asserted nothing. D2's throw plus the
  `scrollLeft > 0` read-back is strictly stronger.
  - Overflow evidence: sources (foldered `min-width: 840px`, `SourceListTable.css:31-35`) and connectors
    (`.connectors-page__table min-width: 880px`, `ConnectorsPage.css:40-45`) overflow at 390 px.
  - Pipelines: I did not confirm a fixed `min-width` in `PipelineListTable.css`. D2's record-and-skip clause covers this,
    and the executor will measure it.
- Nothing in Pinned's 390 px tests is missing from the table. I enumerated every `expect`/action at 79-159.

**Every "Moved" item has a failable assertion (D2) and a red mutation (3.2)**

- G4: the assertion is `scrollLeft > 0`, and mutation (a) removes the scroll. A fresh page has `scrollLeft` 0, so (a)
  goes red. The no-ancestor throw has mutation (b).
- G8/G9: mutation (c) moves each bound past the logged inset + 1. The inset is about 12 px of body padding inside the
  scroller rect, so a bound beyond it must go red. It is stated per edge, and the log carries `scroller.left/right`.
- G11: mutation (d) uses a floor of 1000, against button widths of about 366 px, so it goes red.
- The tasks.md stop rule and C1 cover any mutation that stays green.

**D3 settle approach**

- The premise is real. `.dashboard-list__delete-cancel-btn` transitions `background-color`, `border-color` and `color` over
  `--app-transition` (`DashboardList.rows.css:106-109`; `theme.root.css:68`, 0.16 s).
  - The sheet rule sets the rest `background: transparent`.
  - The sheet hover sets `--app-surface-soft` (light) or `--app-surface-strong` (dark).
  - So the background really moves through intermediate values after `mouse.move(5,5)`.
- The mechanism is correct:
  - `el.matches(":hover")` polled until it changes closes the input-to-hover lag.
  - `Element.getAnimations()` flushes pending style, so the just-triggered CSSTransitions are present and awaited.
  - Rejections are swallowed, as `atRest` does.
  - Keeping transitions enabled keeps the hover read honest.
- The option (`.dashboard-list__move-option`) has no transition, so the un-settled `optionHover` read (States:62) is not
  a hidden instance of the same bug. Scoping D3 to Cancel is right.

**D4 mutation**

- `expect(cancelAtRest.bg).toBe(cancelRest.bg)` compares the true rest value (`cancelRest` is read before Cancel was
  ever hovered) with the read taken two evaluate round-trips after hover-out. Those round-trips take tens of ms, well
  inside 160 ms.
- It should go red today. A green result triggers the stop rule. One way the premise could be wrong: a
  reduced-motion/`data-motion` default gives `--app-transition: 0.01ms` (`theme.appearance.css:56`, 72). The stop rule
  would report that rather than paper over it.
- Green after the fix with `--repeat-each 3`, and the red run is committed first. Both are sound.

**D5 runtime**: the plan drops six seeded tests and replaces a 400 ms wait with about 0.16 s. The before/after
measurement uses the same machine, DB and 2 workers. Sound.

### Verdict: CONFIRM

### Non-blocking notes

1. tasks.md 2.4's dead-code list is incomplete. Once `seed` and the 390 px describes go, these are also dead:
   - `FOLDER_KIND`, `SEGMENT` and `Kind`
   - the `file`, `post`, `saved`, `seedFolder`, `seedPipeline` and `seedSource` imports
   - the `type Page` import

   The zero-warnings ESLint in 3.3 will catch them, but listing them saves a cycle.
2. tasks.md 3.2 (b) says "the ancestor walk" and there are two: G4's opener walk and G8/G9's group walk. Run (b) against
   each walk separately, so both throw guards are proven.
3. D2's "skip that assertion for that cell only" clause should be exercised only if a measured cell really does not
   overflow (most likely pipelines, which I could not confirm statically). Record which cell and its `scrollWidth`/`clientWidth`.
