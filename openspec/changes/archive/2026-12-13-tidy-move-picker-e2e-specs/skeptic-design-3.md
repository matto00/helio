## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed cold against the artifacts (ticket.md, proposal.md, design.md, tasks.md) and the code at HEAD
`19d6203be22f60d3581b89d9b4272d3beb6810de` (the worktree has only the untracked change dir). No servers started; every
finding below rests on file reads with cited lines.

### What I verified (with evidence)

- **D1 rows against the specs.** I compared each row with `e2e/hel2078-move-picker-pinned.spec.ts` (Pinned),
  `e2e/hel2097-move-picker-sheet.spec.ts` (Sheet), `e2e/hel2097-move-picker-sheet-states.spec.ts` (States) and
  `e2e/support/hel2097MovePicker.ts` (Helper).
  - G1: the context matches (Pinned:82-87 = Sheet:23-28). The theme x table loop is at Sheet:47-49. The LONG-name
    fixture difference is stated correctly (Sheet:30, 49).
  - G2: Helper:30-61 seeds the same items as Pinned:35-67, plus Archive (Helper:59). Correct.
  - G3: Sheet:43-44. Correct.
  - G5: the opener is Helper:91-101. It is the same opener as Pinned:113-118. Correct.
  - G6: Sheet:57 (`atRest` asserts the sheet is visible) and Sheet:60 (Raw inside the named group is focused). With the
    button geometry reads, this is adequate.
  - G7: the order assertion is at Sheet:99-106. Correct.
  - G10: Sheet:108. Correct.
  - G14 and G15: Sheet:132-137 run for all three tables. The sources pick uses the same "Spare source" as Pinned.
    Correct.
  - G16: the dark-theme removal is argued, and the rationale is sound. Nothing on the filing path is theme-scoped.
  - G12 and G13 are evidence, not guarantees. Correct.
- **G8/G9 scroller premise.** `.ui-modal__body` sets `overflow-y: auto` and leaves `overflow-x` unset
  (`frontend/src/shared/ui/Modal.css:187-195`). A visible axis next to a non-visible one computes to `auto`, so the walk
  stops at the body. The group is the body's direct child (`MovePicker.tsx:158-170`; `.dashboard-list__move` has no
  overflow, `DashboardList.folders.css:170-176`). The design's claim holds.
- **G4 precondition.** The design says HEL-2097's `red-probe.md` reports that all three tables overflow at 390 px. That
  file does not say so. It reports the *no-folder* sources table at wrapper width, meaning it does not overflow
  (`openspec/changes/archive/2026-12-12-move-picker-near-trigger/red-probe.md`, last paragraph). The conclusion still
  holds for the seeded, foldered fixture: `.source-list-table--foldered { min-width: 840px }` at <= 640 px
  (`SourceListTable.css:31-35`), the pipelines table is 700 px and the connectors table 880 px. Each has an
  `overflow-x: auto` scroller (`SourceListTable.css:115-116`, `PipelineListTable.css:28`, `ConnectorsPage.css:77`). The
  `scrollLeft > 0` assertion is therefore failable on all six cells. Only the citation is off (non-blocking note 1).
- **D3.** Cancel's base rule transitions background, border and colour over `--app-transition`
  (`DashboardList.rows.css:94-110`; `theme.root.css:68` = 0.16 s). The sheet rule in `MovePicker.css:29-50` does not
  override `transition`. The option (`DashboardList.folders.css:184-192`) has no transition, so the un-settled option
  reads at States:60-62 are not a hidden instance of the same flaw.
  - The approach is sound. Polling `:hover` closes the lag between the mouse event and the hover state. Calling
    `getAnimations()` flushes style, so the CSS transition exists by the time it is awaited.
  - Keeping transitions on is correct, because the hovered fill is what States asserts.
  - Settling before the baseline `cancelRest` read is harmless: Cancel has not been hovered at that point.
- **D4.** The mutation compares `cancelAtRest.bg` with `cancelRest.bg`. At rest the value is the transparent fill from
  `MovePicker.css:39`. A read a few ms into a 160 ms hover-out is a partly faded fill, so red is the expected result
  before the fix. If it is not red, the plan stops and reports. The red run is committed before States is edited,
  as C12 requires.
- **Mutation 3.2 (b).** No app stylesheet sets `overflow` on `html`. A walk started at `document.body` climbs to `html`,
  then to `null`, and throws. It can go red.
- **Mutation 3.2 (c): cannot go red as written.** Inside the sheet the scroller (`.ui-modal__body`) has
  `padding: var(--space-3)` (`BottomSheet.css:55-57`, inside `@media (max-width: 768px)`; `--space-3` is 12 px,
  `theme.root.css:49`). The group has `padding: 0` (`MovePicker.css:26`), and every option and Cancel is `width: 100%`
  (`MovePicker.css:31`). So every control's left edge is `scroller.left + 12` and its right edge `scroller.right - 12`.
  The planned mutation `b.left >= scroller.left + 1` (and its mirror `b.right <= scroller.right - 1`) stays green. The
  only proof planned for G8 and G9 would not show that those assertions can fail. Tasks 3.2 also has no rule for a
  mutation that stays green; D4 has one.
- **Mutation 3.2 (d).** The real widths are about 366 px, so a floor of 1000 goes red. It can go red.
- **AC coverage.**
  - AC1 is covered by the D1 table.
  - AC2 is covered by D3, D4 and tasks 1.2 and 2.2.
  - AC3 is covered by D5 and tasks 1.1 and 3.1.
  - The ticket's "keep HEL-2078's own guarantees" condition holds: `e2e/hel2078-deeplink-pipelines-list.spec.ts` is
    untouched, and the 1280 px half of Pinned stays.
  - There is no scope drift. The change touches the e2e files only, and `skip_specs` is justified.

### Verdict: REFUTE

### Change Requests

1. **Make mutation 3.2 (c) able to go red (tasks.md 3.2 (c); design.md D2).** The sheet's scroller pads its content by
   `--space-3` = 12 px (`BottomSheet.css:55-57`). Shrinking the bound by 1 px therefore leaves the G8 and G9 assertions
   green. Specify a mutation that crosses the real inset, and state it for both edges separately. Either of these works:
   - Move the bound past the measured edge, e.g. `b.left >= scroller.left + 13` and `b.right <= scroller.right - 13`.
     Better, derive the offset from the logged inset plus 1, so the mutation does not depend on today's token value.
   - Use an injected-style perturbation that puts a control outside the scroller box.

   Also have the `M|` log line include `scroller.left`/`scroller.right`. The inset that makes the mutation red is then
   recorded evidence, not an inference.
2. **Add a stop rule to tasks 3.2 for every mutation, matching D4.** If any of mutations (a)-(d) stays green, stop and
   report that the moved assertion is not proven failable. Do not record the result and proceed. As planned, (c) would
   have reached the evaluator as a "recorded" mutation that never went red.

### Non-blocking notes

1. design.md D2 cites HEL-2097's `red-probe.md` for "all three tables overflow at 390 px". That file says the opposite
   for a no-folder sources table. Cite `SourceListTable.css:31-35`, the foldered 840 px `min-width` that the seeded
   fixture triggers, instead. The precondition itself holds.
2. Against the sheet, `scroller.left` is the dialog's left edge, which is about 0 (full-width sheet, no side borders,
   `BottomSheet.css:7-18`). G8 is therefore nearly the same check as Sheet:110's `>= 0`. That is fine as a faithful
   move. It does mean the 3.2 (c) mutation is the only thing showing G8 is a separate assertion.
