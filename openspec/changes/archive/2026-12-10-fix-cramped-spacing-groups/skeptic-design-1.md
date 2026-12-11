## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5e4b57e256849b9204156b3fd07436c38281a552. The planning artifacts are untracked in the worktree. Every
Context claim below was checked against the live source. I did not start servers: this gate judges the plan, and the
static facts were enough to decide it.

### What I verified (with evidence)

- **Steps list (Context 1): CONFIRMED.** `PipelineSpine.layout.css:154-162` draws the line at
  `left: calc(var(--space-2) + 12px)`, 1 px wide, spanning the whole `<ol>`. `:170-172` sets
  `.spine-lane--sub { margin: ... var(--space-5) }`. `SpineLane.tsx:108-141` renders the sub-lane recursively inside the
  parent's `<li class="spine-lane__item">`. So the sub-lane label and its rows start at x=20, on the parent line at
  x=20..21. D2's indent (8+12+1+8 = 29 px) gives an 8 px clearance at every depth (depth 2: ancestor line at 49..50,
  lane starting at 58). The arithmetic matches the spec requirement.
- **SQL tab (Context 5): CONFIRMED.** `.sql-tab` has no rule outside the 430 px media query (`forms/SqlTab.css`), so
  its fields stack with no gap. `e2e/hel2010-source-warning-spacing.spec.ts:326-334` pins host → port at `near(..., 0)`.
- **Add-source labels (Context 4): broadly confirmed.** For dataset, text, pdf and image, `AddSourceModal.tsx:154-176`
  renders the name field, `SourceTypeToggle` and the form as bare fragments in the modal body. Nothing in the body gaps
  them. `StaticSourceForm.tsx:165` puts "Declare the fields..." first in its form, directly under the type chips.
- **Panel header (Context 3): partly wrong.** All four controls already render 24x24 on desktop:
  - IconButton `--xs` is 24px (`IconButton.css:38-40`).
  - The ActionsMenu trigger is 24px (`PanelGrid.layout.css:147-150`).
  - The handle is 24px (`:190-192`).

  What actually differs is shape and border:
  - Refresh is a pill (`:161-163`). Fullscreen has no override, so it keeps `--app-radius-sm` from `IconButton.css:17`.
    The menu trigger and handle are pills.
  - At ≤768px, `IconButton.css:124-129` makes the secondary IconButtons' borders transparent (refresh, fullscreen).
    The menu trigger (`Popover.css:10`) and the handle keep their 1px border.

  So a circle sits next to a rounded square, and bordered boxes sit next to borderless ones. That reads as "different
  sizes" while the rects are identical.
- **Schema editor (Context 2): misattributed.** "Save schema" is `add-source-modal__btn` at `--control-md`
  (`DatasetSchemaEditor.tsx:311-319`, `AddSourceModal.css:212`), in the Schema section. The pager is not in
  `DatasetSchemaEditor` at all. It is in `DatasetRowGridSections.tsx:37-70`, in the Rows section's toolbar, next to
  "Add row" and "Refresh". All four toolbar buttons are bare `<button>`s at `--control-sm`
  (`DatasetRowGrid.css:13-14`). The toolbar gap is `--space-3` and the pager's inner gap is `--space-2`.
  `SourceDetailPanel.tsx:320-328` shows the two are separate `<section>`s.
- **HEL-2010 interaction.** The TLS warning sits inside the toggle's field (`SqlTab.tsx:188-196`), and its 8 px comes
  from that field's `gap: var(--space-2)`. The warning → role-hint 8 px comes from `.add-source-modal__hint`'s
  `margin: var(--space-2) 0 0` (`AddSourceModal.css:126-130`).
- **Scope and AC coverage.**
  - Every ticket example and AC, plus the four folded-in HEL-2050 ACs, maps to a task: 1.2, 3.1-3.5, 4.1 and 5.3.
  - HEL-2054 and HEL-2051 are correctly listed on the PR and not fixed.
  - The non-goals keep this change out of HEL-2033, HEL-2032 and HEL-2030.
  - There is no API or schema impact, so no contract delta is needed.
  - Grep found no TODO, TBD or placeholder text.

### Verdict: REFUTE

### Change Requests

1. **Panel header: the spec requirement cannot go red, and it misses the real defect.** The requirement in
   `specs/ui-spacing-consistency/spec.md` ("Panel header icon buttons share one size", scenario "Output panel in edit
   mode") asserts only equal width and height. On current code all four are already 24x24, so task 2.2 (red first, per
   C5) can't produce a failing run.

   What differs is radius (the fullscreen button is `--app-radius-sm`, the others are pills) and border treatment
   (≤768px makes the IconButton borders transparent while the menu trigger and handle keep theirs). D4 already
   intends "same radius, same border treatment". Make the spec say so too:
   - Equal computed `border-radius`, `border-*-width` and `border-*-color` across the four controls.
   - Checked at desktop width and at ≤768px.
   - Correct design.md Context 3 to state these measured causes as the leading hypothesis, to be confirmed in task 1.3.
2. **The SQL tab fix as designed breaks HEL-2010's 8 px, which C7 forbids.** D5 says ".sql-tab gets the same flex
   column and gap as the other forms" (`--space-4`, 16 px). With that gap, warning → role hint becomes 16 px of gap
   plus the hint's existing 8 px top margin, which is 24 px. That fails `near(below, 8)` in
   `e2e/hel2010-source-warning-spacing.spec.ts:323`.

   The plan also requires role hint → Query to equal the field gap. Decide in D5 how the role hint attaches so that
   warning → hint stays 8 px and hint → Query is the field gap. For example: move the hint into the TLS toggle's field
   group, or zero its top margin inside a flex parent. Also state what toggle → hint should be when the warning is
   hidden (verify on).
3. **Schema editor: define the button group and its token.** The pager is in `DatasetRowGridSections.tsx` with
   "Add row" and "Refresh" (all `--control-sm`). "Save schema" is `--control-md`, in a separate section. D3's rule
   ("the group's existing primary button's token") would raise Prev and Next to `--control-md` and leave "Add row" and
   "Refresh" at `--control-sm`. That creates a new height mismatch inside the actual toolbar.

   Revise Context 2, D3 and the spec scenario to:
   - name the real files (`DatasetRowGridSections.tsx`, `DatasetRowGrid.css`);
   - say whether the whole Rows toolbar is included and which single `--control-*` token applies;
   - define the owner's "uneven spacing": the vertical gap between the Save row and the Rows section, and/or the
     toolbar's `--space-3` against the pager's `--space-2`, with the target value.

### Non-blocking notes

- D2: define the lane-line x and the sub-lane indent from one custom property, as D2 already suggests, so they can't
  drift apart. The hover grip (`.spine-row__grip`, `left: calc(-1 * var(--space-3))`) of a depth-1 row will sit near
  or over the parent line after the move. That is not shading, but check it in screenshots.
- Context 4: the dataset, text, pdf and image paths share one cause: fragments in a `.ui-modal__body` that has no
  stacking gap. Fix it with a modal-scoped wrapper, not a change to shared `Modal.css`. The Risks section already
  points this way.
- The steps-list spec says "at desktop and phone widths". The phone layout appears to reuse `SpineLane` (via
  `pipelineMobileTestKit.tsx`). Confirm that in task 1.2 so the 390 px assertion measures the same component.
