## Context

The owner named six cramped spots (ticket.md). Static reading of current main (5e4b57e25) gives likely causes, which the
executor MUST confirm by measurement in the running app before changing anything (systematic-debugging law: no fix
without a probe-confirmed root cause):

1. Steps list (`frontend/src/features/pipelines/ui/spine/PipelineSpine.layout.css`): the lane line is
   `.spine-lane__steps::before` at `left: calc(var(--space-2) + 12px)` (x = 20 px) and spans the whole `<ol>`, nested
   branch lanes included. A branch lane (`.spine-lane--sub`) is indented by `margin-left: var(--space-5)` (20 px), so its
   label and its shaded rows (`.spine-row--selected`, hover) start at x = 20, on top of the parent line. Branch lanes
   render from `SpineLane.tsx` recursively, so the same offset repeats at every depth.
2. Schema editor, i.e. the dataset source's editing controls on the source detail panel (`SourceDetailPanel.tsx`
   renders two separate sections). "Save schema" (`DatasetSchemaEditor.tsx`) is an `add-source-modal__btn` at
   `--control-md` in the Schema section. The pager is NOT in the schema editor: it is in the Rows section toolbar
   (`DatasetRowGridSections.tsx`, styled by `DatasetRowGrid.css`) beside "Add row" and "Refresh", all bare buttons at
   `--control-sm` (28 px). The toolbar gap is `--space-3` and the pager's inner gap `--space-2`. So the owner sees a
   32 px button stacked over 28 px buttons, with two different horizontal gaps in the toolbar.
3. Panel header (`PanelCardHeader.tsx`, `grid/PanelGrid.layout.css`): all four controls already render 24x24 (IconButton
   `xs`, the 24 px trigger and handle rules). The leading hypothesis (skeptic round 1, to confirm in task 1.3) is that
   what reads as "different sizes" is shape and border: fullscreen has no pill override and keeps `--app-radius-sm`
   (`IconButton.css`) while refresh, menu trigger and handle are pills; at 768 px or narrower `IconButton.css` makes
   the secondary IconButtons' borders transparent while the menu trigger (`Popover.css`) and handle keep a 1 px
   border.
4. Add-source modal (`AddSourceModal.tsx` and `forms/*`): for dataset, text, PDF and image, the name field,
   `SourceTypeToggle` and the form render as bare fragments in `.ui-modal__body`, which has no stacking gap, so labels
   directly after a control have no top gap; "Declare the fields for your dataset." (`forms/StaticSourceForm.tsx`) touches the type chips; the
   field table action column is misaligned.
5. SQL form (`forms/SqlTab.tsx`): `.sql-tab` is a block div, so its fields get no flex gap (0 px host → port and role
   note → Query; HEL-2050's diagnosis); the action row does not reach the form's edges.
6. "Ingestion method" (`forms/UnstructuredSourceForm.tsx`) label touches the chip row above.

HEL-2030 (flat panels), HEL-2031 and HEL-2028 slice 1 merged after the ticket was filed; any example already fixed is
recorded in this file with its measurement and a screenshot, not re-fixed.

### Measured before (task 1.2/1.3; light theme, desktop 1280 unless stated; dark geometry is identical, screenshots in both themes in `.concertino/runs/HEL-2034/evidence/`)

Measured with getBoundingClientRect / getComputedStyle in the running app on main 5e4b57e25 (probe output kept in
`.concertino/runs/HEL-2034/evidence/probe-measurements.txt`).

| # | Example | Measurement | Verdict on the Context claim |
|---|---------|-------------|------------------------------|
| 1 | Steps list | parent line right edge x = 341; depth-1 label and first row left = 340 (gap -1 px); depth 2: line rights [361, 341], label/row left = 360 (gap -1 px to the depth-1 line); phone 390 px: line right 37, label/row left 32 (gap -5 px), depth 2 rights [57, 37], left 52 | CONFIRMED (the same `SpineLane` renders at 390 px) |
| 2 | Schema save + rows toolbar | "Save schema" 32 px tall; Add row / Refresh / Prev / Next 28 px; Add row to Refresh gap 12 px; Prev to "Page 1" label gap 8 px; Save row to the Rows section 0 px (the Rows `h4` supplies the visible space) | CONFIRMED (32 vs 28, gaps 12 vs 8) |
| 3 | Panel header | refresh / fullscreen / menu / handle all 24 x 24; radius refresh, menu, handle 9999px, fullscreen 6px; border widths all 1px 1px 1px 1px; border colour all `rgba(33, 29, 25, 0.11)` (light) at 1280 | PARTLY WRONG: only the radius differs. The 768 px border claim is moot: at 768 px the dashboard renders the phone card, which has no `.panel-grid-card__actions` (0 elements), so `IconButton.css`' 768 px border rule never meets the four header controls |
| 4 | Add-source modal (dataset) | Source name field to Source type field 0 px; Source type field to "Declare the fields..." hint 0 px; hint to table 16 px; field table action `td` is `display: flex` (29 px tall in a 41 px row, centre 318.5 vs input centre 324: 5.5 px high) | CONFIRMED; the action cell's `display: flex` (not a table cell) is the misalignment cause |
| 5 | SQL form | host to port field 0 px; role note to Query: no gap (note `margin-top` 8 px only); action row = fields' left 391 / right 889, but "Infer schema" starts at 489 (right-aligned: `.add-source-modal__actions--between` has no CSS rule, so the base `justify-content: flex-end` wins); all three buttons 32 px | CONFIRMED + corrected cause for the edges: the `--between` modifier is undefined |
| 6 | Ingestion method | label top to the Source type field bottom: 0 px (text/PDF/image) | CONFIRMED |

## Goals / Non-Goals

Goals: the four requirements in `specs/ui-spacing-consistency/spec.md`; a sibling audit of the three patterns.

Non-goals: see proposal.md. In particular no change to the pipeline detail page layout or pane sizing (HEL-2033 is
running there), the dashboard toolbar / refine dialog (HEL-2032), or the appearance popover (HEL-2030).

## Decisions

**D1. Measure, then fix; tokens only.** Every gap and size is set from `--space-*` and `--control-*` tokens (DESIGN.md
"Spacing", "Control metrics"); the existing literal `12px` (half the step badge) may stay in calc expressions that
already use it. No new tokens. If a rule genuinely needs one, DESIGN.md changes in the same commit.

**D2. Steps list: indent branch lanes past the parent line.** A branch lane's left offset becomes the parent line's x
plus its 1 px width plus a `--space-2` clearance, expressed with the same tokens as the line
(`calc(var(--space-2) + 12px + 1px + var(--space-2))` or an equivalent custom property defined once next to the line
rule, so the line position and the indent cannot drift apart). Shaded rows inside a lane keep their full width from the
lane's own left edge; the row's own lane line passing under its badge is intentional (badges sit on the line) and is
not a "touch". The label keeps its `--space-1` bottom gap. The line's x and the branch indent are both derived from ONE custom
property defined next to the line rule, so they cannot drift apart. After the move, check the hover grip
(`.spine-row__grip`, `left: calc(-1 * var(--space-3))`) of a depth-1 row against the parent line in screenshots. The
phone layout must be confirmed (task 1.2) to render the same `SpineLane` before the 390 px measurement relies on it.
Only row/lane styling changes; no pane or grid change.
Alternative rejected: inset the shading (padding-left on the row) instead of moving the lane, because the label would
still sit on the parent line.

**D3. Button groups: one control height per group.** In each named group, every button uses the same `--control-*`
height and the row uses one `--space-*` gap. For the dataset editing controls (Context 2), the group is "Save schema"
plus the WHOLE Rows toolbar ("Add row", "Refresh", Prev, Next), and the token is `--control-md` (DESIGN.md: the default
for buttons; these are panel content, not bar chrome). The change is one rule on `.dataset-row-grid__toolbar button`
(`DatasetRowGrid.css`, whose only consumer is the source detail panel's dataset view, to re-verify with a grep), plus
the "Page N" label's line box centred in the same height. "Uneven spacing" is defined and fixed as: the toolbar's gap
and the pager's inner gap become one value, `--space-2`, everywhere in the toolbar (a pager pushed to the far edge
keeps its `margin-left: auto` if it has one); the vertical gap between the Schema section's save row and the Rows
section is measured in task 1.2 and set to the panel's existing section gap token if it differs (record both values). The SQL form's action row: the first button's left edge aligns with the fields' left edge and "Create source" with
their right edge (the shared `.add-source-modal__actions` row, checked across every source form that uses it).

**D4. Panel header: one box.** Refresh, fullscreen, actions-menu trigger and drag handle keep the 24 px dense-row size
(DESIGN.md "Icon-only buttons") and get the same computed `border-radius` (pill, matching three of the four today) and
the same border width and colour at every width: the fullscreen button gets the pill override refresh already has.
EXECUTION OUTCOME (measured): the only difference was the fullscreen radius (6 px vs 9999 px); the one-line pill
override on `.panel-grid-card__fullscreen-btn` (a class shared with the story card's fullscreen button, whose menu
trigger is already a pill) is the whole fix. The planned 768 px border override was NOT written: at 768 px or narrower
the dashboard renders the phone card, which has no `.panel-grid-card__actions` at all (0 elements measured), so the
`IconButton.css` 768 px transparent-border rule never meets the four header controls. The e2e spec asserts the full
box (size, radius, border widths and colours) in view and edit mode at 1280 px, and at 768 px asserts that whatever
header controls render match (the phone card renders none). Touch expanders under `(hover: none)` and the HEL-1675
hover-gating rules are kept. Check every panel kind that renders this header (chart, table, metric, text, insight,
form, group panel from HEL-2028, story card) and the removed-panel card.

**D5. Add-source modal: one vertical rhythm.** The modal's form body and each source form (CSV, REST, SQL, static
dataset, unstructured/text/PDF, image) stack fields with one gap token (the form's existing `--space-4` per HEL-2050's
measurement, to confirm), labels sit `--space-1` or `--space-2` (one choice, recorded here after measurement) above
their own field, and helper text keeps the same label-to-control gap from the controls it introduces. For dataset, text,
PDF and image the gap comes from a wrapper scoped to the add-source modal (around the name field, type toggle and
form), never from the shared `Modal.css`. The SQL tab gets the same flex column and gap as the other forms (HEL-2050,
folded in by owner triage 2026-12-10). The read-only role note attaches to the TLS group, not to the column: it moves
inside the TLS toggle's field group (whose `gap: var(--space-2)` already places the warning 8 px below the toggle),
and its own `margin-top` is zeroed in that context. Result, all measured by the e2e spec: toggle → warning 8 px,
warning → role note 8 px (HEL-2010's values unchanged), role note → "Query" label = the column's field gap, and with
the warning hidden (verify on) toggle → role note 8 px. If moving the note breaks an accessibility relation (e.g. an
`aria-describedby`), keep the relation and note it here. HEL-2010's TLS
warning spacing (8 / 8 px) and the 12 px confirm-row gap stay exactly as measured by
`e2e/hel2010-source-warning-spacing.spec.ts`; only that spec's host → port and role note → Query assertions (0 px,
documenting the bug) change, to the new gap.

**D6. Sibling audit.** Grep the frontend for the same three patterns (shaded/selected rows adjacent to rules or lines;
labels or helper text with no top gap after a control; button groups mixing control heights) and record each hit in a
table in this file: fixed here (if a one-rule CSS change inside an already-touched component or a shared token rule) or
listed on the PR for a follow-up triage escalation. HEL-2051 and HEL-2054 are listed on the PR, not fixed (owner
triage 2026-12-10: standalone).

Sibling audit result (task 4.1):

| Hit | Pattern | Disposition |
|-----|---------|-------------|
| Source detail panel: the Rows section's top rule sat 0 px under the Schema section's Save button (the Rows section lacked the `margin-top: var(--space-3)` its siblings have) | shaded/ruled edge adjacent to a control | FIXED (`SourceDetailPanel.css`, one rule; asserted: 12 px) |
| Dataset draft-row Save/Cancel and conflict Retry/Discard/Delete buttons at `--control-sm` in the same panel as the `--control-md` toolbar | button heights in one panel | FIXED (`DatasetRowGrid.css`, one rule, `--control-md`) |
| Rows toolbar at 390 px squeezed "Add row" and "Page 1" onto two lines | label wrapping in a button group | FIXED (`flex-wrap: wrap` + `white-space: nowrap`, same rule block; pager drops to its own line) |
| Story card header's fullscreen button shares `.panel-grid-card__fullscreen-btn` | header icon button shape | FIXED by the same pill rule (consistent with its menu trigger); not separately screenshotted |
| Field declaration table action `td` `display: flex` also affects the schema editor on the source detail panel | table cell turned flex | FIXED (same component, both consumers) |
| `InferredFieldsTable` CSV note: `.add-source-modal__hint` keeps its 8 px top margin inside a 16 px form gap, so 24 px above it | helper text gap (too large, not cramped) | LISTED for the PR |
| Dataset schema editor field table at 390 px: Name input squeezed to about 48 px, table scrolls horizontally | phone layout of the field table | LISTED for the PR |
| CSS files that mix `--control-sm` and `--control-md` heights (`IconButton.css`, `EmptyState.css`, `PreferencesEditor.css`, `MfaSecuritySection.css`, `PanelDetailModal.css`, `PanelDetailModal.sections.css`, `DashboardList.controls.css`, `DashboardList.rows.css`, `FirstRunDropZone.css`) | button groups mixing heights | LISTED for the PR: found by grep only, not individually reviewed or measured; each needs its own triage |
| HEL-2054 (ConfirmInline row wraps labels at 390 px), HEL-2051 (/sources list at 390 px) | owner-ruled standalone | LISTED for the PR, not fixed |

Before / after evidence (`.concertino/runs/HEL-2034/evidence/`, light and dark): `before-1-steps-*` / `after-1-steps-*`
(desktop and phone), `before-2-schema-*` / `after-2-schema-*` (after also at 390), `before-3-*` / `after-3-panel-header-*`,
`before-4-modal-*` / `after-4-modal-*` and `*-dataset-fields-*` (desktop and phone), `before-5-*` / `after-5-*` (SQL),
`before-6-modal-text-light.png` and `before-6-modal-text-dark.png` (Ingestion method; the after pair is
`after-4-modal-desktop-TextMarkdown-*`). The dark before (`before-6-modal-text-dark.png`, also
`before-4-modal-desktop-TextMarkdown-dark.png` and `before-4-modal-phone-TextMarkdown-dark.png`) was captured in cycle 2
on base `5e4b57e25` by checking out only the base `AddSourceModal.tsx`/`.css` over the running lane app and restoring
them afterwards (no residue).

Cycle 3 evidence (skeptic round 1), all captured the same way (base 5e4b57e25 files checked out over the running lane app,
then restored from HEAD, no residue):
- Example 5b, the SQL Infer / Test / Create row, scrolled into view: `before-5-sql-actions-{light,dark}.png` (Infer starts
  at 489, row right-aligned, Query field touching it) and `after-5-sql-actions-{light,dark}.png` (Infer at 391 and Create
  ending at 889, flush with the fields). The earlier `*-5-modal-sql-*` shots stop at the top of the modal and do not show
  this row.
- Example 1 at 390 px with the "Edit step" sheet closed: `before-1-steps-list-phone-{light,dark}.png` and
  `after-1-steps-list-phone-{light,dark}.png`. The row shown is the SELECTED depth-2 row (orange outline; the selection
  survives closing the sheet) and the pointer hovers it, so the lane labels, the ancestor lines and the shaded row are all
  visible. The older `*-1-steps-phone-*` shots have the sheet open and are not the phone evidence.

Cycle 4 evidence (skeptic round 2): the SQL split action row at 390 px. `before-5-sql-actions-phone-{light,dark}.png` (base)
and `after-5-sql-actions-phone-{light,dark}.png`: Infer and Test on the first line at the leading edge, Create source
wrapped to the second line at the trailing edge (223-350, fields 40-350). The fix is `justify-content: flex-start` plus
`margin-left: auto` on the last child, replacing `space-between`, which had left the lone wrapped Create at the leading
edge (40-167); red run in `red-run-2.txt`. Desktop is unchanged (Infer 391, Create ends 889).

PR note: branch lanes now indent about 9 px more per depth, so a depth-2 step title truncates sooner in the default
desktop pane (the selected depth-2 row reads "Limit r..." where base read "Limit rows"); clearing the ancestor line at that
width costs it, and pane sizing is HEL-2033's.

**D7. Proof.** One e2e measurement suite (split per area so no file passes ~400 lines), written and run RED on the
unchanged code first and committed as `.txt` evidence: steps-list gap at depth 1 and 2 (selected row and label vs every
ancestor line), equal heights in each named button group, equal panel header icon boxes, add-source modal gaps (no
0 px pair; labels after a control; SQL tab). Each assertion is mutation-checked (revert the one CSS rule, the test goes
red). Before/after screenshots of each example in light and dark go to `.concertino/runs/HEL-2034/evidence/` in the
main checkout and are listed on the PR.

**Design-gate round 2 notes (binding for execution).**
- HEL-2010 spec: only its host → port `near(fieldPair, 0)` assertion (and comment) changes; its role hint → Query
  check is only a not-NaN check and stays as is. Assert the new hint → Query gap in the HEL-2034 spec.
- D4: scope the fullscreen pill override to the fullscreen button's own class, never
  `.panel-grid-card__actions .ui-icon-btn` (the delete-confirm "x" in the same row is deliberately not circular, per
  the HEL-579 comment). Any border-colour override also lists `:hover` (DESIGN.md "Chrome surfaces"). Task 1.3 records
  all four controls' computed border colours (the menu trigger's comes from `Popover.css`) before the fix.

## Risks / Trade-offs

- Shared styles reach many screens (ActionsMenu trigger, IconButton, `.add-source-modal__actions`). Mitigation: scope
  each change to the header/modal selector where possible; enumerate callers of any shared rule that changes and check
  each in the running app.
- Moving branch lanes right narrows them by about 9 px at each depth; on a 390 px phone a deep branch could truncate
  labels sooner. Check depth 2 at 390 px.
- HEL-2033 touches the same page. Merge main before the final gate and resolve conflicts keeping both changes.
