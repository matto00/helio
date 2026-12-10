## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 90bac6e928643cfca2d9f6128b3e00b129959457 (red 9c625b33a, fix 90bac6e92) against the live base
5e4b57e256849b9204156b3fd07436c38281a552 (resolve-review-base.sh, origin/main).

### Phase 1: Spec Review — FAIL

- AC "each example fixed": PASS by fresh measurement (see Phase 3). AC "before and after screenshots in light and
  dark": PARTIAL. In `.concertino/runs/HEL-2034/evidence/`, example 6 (Ingestion method) has before screenshots only in
  light: `before-6-modal-text-light.png`, `before-4-modal-desktop-TextMarkdown-light.png` and
  `before-4-modal-phone-TextMarkdown-light.png`. No dark before exists for Text/Markdown, PDF or Image. Every other
  example has a light and dark before/after pair. Examples 1, 2, 3 and 5 have both pairs. Example 4 has the
  dataset-fields pairs in both themes and Manual dark at phone width.
- Steps-list clearance at every depth, equal button heights per group, one panel-header box, one modal spacing rule,
  sibling audit listed (design.md D6): PASS.
- HEL-2050 fold-in: PASS. The SQL tab gaps are 16 px. TLS toggle to warning to role note is 8 / 8 px, at desktop and
  390 px, in both themes. In `e2e/hel2010-source-warning-spacing.spec.ts` only the host-to-port `near(fieldPair, 0)` line
  and its comment changed (to 16). Its 8/8 and 12 px assertions are untouched, and they pass in my run.
- The edited 768 px spec scenario ("the phone card renders no header controls, so the set is empty") is TRUE, and I
  accept the vacuous form. Checked in the running app:
  - The desktop grid needs a container of at least 768 px (`panelGridConfig.breakpoints.sm`, a container query). The
    container is always narrower than the viewport: 465 px at a 769 px viewport with the list open, and 804 px at
    860 px with the list collapsed. So header controls only ever render at viewports wider than 768 px. That means
    `IconButton.css`' `max-width: 768px` transparent-border rule can never meet them.
  - At 860 px (tablet width), fullscreen, menu and handle measured 24 px, 9999px radius and the same 1 px border
    colour.
  - The `(pointer: coarse)` branch only adds the `::after` hit expander and changes no border or radius.
  - design.md Context row 3 matches this.
- The delete-confirm "x" stays square: 24x24 with a 6px radius, measured live with the delete confirm open. The pill
  rule targets only `.panel-grid-card__fullscreen-btn`.
- Scope: no toolbar, refine-dialog or pane-layout change (C8 honoured). C7 honoured, C9 honoured: the largest touched
  or new file is 377 lines (`PipelineMobile.layout.css`), and the new e2e files are at most 251 lines.
- CONSTRAINTS: C5 is partly honoured. The red run predates the fix. But the red commit did not contain the Rows-section
  gap assertion or the 390 px pass of the button-group test; those were added in the fix commit. They are covered by
  the executor's mutation list (`.source-detail-panel__rows margin-top 0`), which I did not re-run. That is acceptable,
  and it is noted here.
- The executor self-reported C2 breaches (one `sed -i`, pipes and redirects on test runs). These are process breaches,
  not code defects, and are recorded here for the orchestrator.
- `files-modified.md` omits `frontend/src/theme/tokenAuditSweep.css.test.ts`, which the diff changes. This is minor.

### Phase 2: Code Review — FAIL

Gates, run fresh in WORKTREE_PATH at 90bac6e92:
- `npm run lint`: 0.
- `npm run format:check`: clean.
- `npm test`: root 128 suites / 1309 tests, frontend 1144 suites / 11708 tests, all pass.
- `npm --prefix frontend run typecheck`: 0.
- `npm --prefix frontend run build`: 0.
- No backend change.

The e2e run used the lane DB, ports 7466/10373 and 2 workers. It covered the four hel2034 specs, hel2010 and hel1080:
19 passed and 2 failed on the first run. Both failing tests passed on a `--repeat-each=2` re-run (6/6):
1. `e2e/hel2034-panel-header-box.spec.ts:50`, in `light 1280 edit`: "menu height should equal refresh height,
   Expected 24, Received 23.999984741210938" (same for the handle). This is a flaky assertion that this change
   introduces. `expectOneBox` compares sub-pixel `getBoundingClientRect` widths and heights with exact `toEqual`.
2. `e2e/hel2010-source-warning-spacing.spec.ts:143` (phone 390, source detail panel): the
   `.source-detail-panel > .sql-tls-warning` panel-level warning was not found within 5 s. That surface is not touched
   by this change, and the test passed twice on re-run. I treat it as a timing flake and do not block on it, but it
   is not on the C11 known-flake list, so record it.

Checklist:
- Tokens and design [mechanical] rules: PASS.
  - Every new gap, margin and height uses `--space-*` or `--control-*`. `--spine-line-w: 1px` is the existing line
    width, moved into a custom property. The `12px` in `--spine-line-x` is the existing half-badge literal (D1).
  - `tokenAuditSweep.css.test.ts`: the two baseline entries only move line numbers (148 to 161, 262 to 280). The
    content at both the old and new lines is the same pre-existing `padding: 4px 4px;` / `padding: 2px;`. No new raw
    literal.
- DRY and modular: PASS. The line x and the branch indent are derived from one custom property, and the phone layout
  overrides the variable, not `left`.
- Accessibility relations: PASS.
  - The `#sql-role-hint` id and `aria-describedby` on Username and Password are unchanged (`SqlTab.test.tsx:42-44`
    passes). The e2e also asserts the relation after the move. DOM reading order is unchanged: the note still follows
    the TLS toggle.
  - `FieldDeclarationTable.tsx`: the buttons, their `aria-label`s and `data-field-remove-for` are unchanged. They only
    gained a wrapper `div`, and the `td` is now `display: table-cell` (measured).
- Shared-rule callers enumerated: PASS.
  - `.add-source-modal__actions--between`: only `SqlTab.tsx:219`. The `.add-source-modal__actions` base rule is
    unchanged, so the StaticSourceForm and UnstructuredSourceForm rows are unaffected.
  - `.add-source-modal__field > .add-source-modal__hint`: only the SQL role note is a direct child. The
    InferredFieldsTable hint sits inside a form fragment and is unaffected.
  - `.add-source-modal__stack`: AddSourceModal only.
  - `DatasetRowGrid.css` and `.source-detail-panel__rows`: the single consumer is `SourceDetailPanel.tsx:327`, via
    `DatasetRowGridSections.tsx`.
  - The pill rule also reaches `StoryPanelCard.tsx:271`'s fullscreen button. That matches its pill menu trigger, and
    no delete "x" is affected.
- Tests meaningful: mostly PASS. The red run shows each area failing for the measured reason.
  - The steps-list and action-cell assertion edits after the red commit do not weaken the check. On base code,
    `.field-declaration-table__actions` is the `td` itself, so `closest("td")` and the measured box are the same
    element as before. The conditional click only avoids toggling a reloaded selection off, and the depth-2 selection
    is still asserted.
  - Mutation checks are the executor's claims. I did not re-run them. I did confirm that the red-run numbers match
    the design.md before-measurements.
  - Defect: the exact float equality in `expectOneBox` (CR1).
- Type safety, security, error handling: N/A, since this is CSS and markup only. Dead code and over-engineering: none
  found.
- Behaviour-preserving: yes. Layout only.

### Phase 3: UI Review — PASS

Measured in the running app on 7466, plus my own e2e run.
- Steps list: depth-1 and depth-2 label and row lefts sit 8 px or more past every ancestor line (desktop dark: label
  and rows clear, as in the screenshot). At phone width: depth 1 at 45 vs line 37, depth 2 at 78 vs lines 70 and 37.
  Label to row is 4 px.
- Dataset toolbar: Save schema, Add row, Refresh, Prev and Next are all 32 px, and the gaps are 8 px. At 390 px the
  pager wraps to its own line, legibly (after-2-schema-390-light).
- SQL row: 32 px, the edges are aligned, and the HEL-2010 values are intact.
- Add-source modal: all seven types measure 16 / 16 / 8, at both widths and in both themes.
- Panel header: fullscreen, menu and handle are one box at 1280 and 860 px. The delete "x" stays square.
- No console errors during the tested dashboard flow.

### Overall: FAIL

### Change Requests
1. `e2e/hel2034-panel-header-box.spec.ts:39-46` (`expectOneBox`): compare `width` and `height` with the shared
   tolerance (`near(b.width, first.width, ...)` / `near(b.height, first.height, ...)` from `support/hel2034-spacing.ts`,
   or round to 0.5 px) instead of exact `toEqual`. Keep the exact comparison for `radius`, `borderWidths` and
   `borderColors`. Observed failure in my run: `light 1280 edit: menu height should equal refresh height, Expected 24,
   Received 23.999984741210938`. As written, this new test will flake in CI.
2. Evidence (ticket AC 1): add dark-theme before screenshots for example 6 (the "Ingestion method" label under the
   Source type chips, Text/Markdown or PDF or Image), captured on unchanged base code (5e4b57e25, e.g. a detached
   scratch worktree). Save them to `.concertino/runs/HEL-2034/evidence/` (e.g. `before-6-modal-text-dark.png`) and list
   them in design.md's before/after list.

### Non-blocking Suggestions
- Add `frontend/src/theme/tokenAuditSweep.css.test.ts` (baseline line-number move only) to `files-modified.md`.
- The panel-header test logs `header controls present` at 768 but does not assert it. Consider `expect(present).toBe(0)`
  with a comment, so that a future layout that shows header controls at 768 px makes the scenario's premise fail
  loudly instead of passing on whatever renders.
- Record the hel2010 phone source-detail-panel timeout (`hel2010-source-warning-spacing.spec.ts:181`) as a flake
  candidate, if it recurs.
- Evaluator housekeeping: one throwaway user (`hel2034-eval-*@example.test`) remains in the lane DB `helio_hel2034`.
  Its dashboard was deleted.
