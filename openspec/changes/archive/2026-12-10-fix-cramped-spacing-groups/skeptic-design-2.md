## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 5e4b57e256849b9204156b3fd07436c38281a552, the same HEAD as round 1. The planning artifacts are
untracked. Round 1's static verifications of the steps list, the add-source fragments and the HEL-2010 interaction still
hold because no code has changed. This round checks whether round 1's three change requests are resolved, and re-checks
each revised claim against the source. I did not start servers: the revisions are static claims, and source reading
settles them.

### What I verified (with evidence)

- **Round-1 CR1 (panel header): RESOLVED.**
  - The spec requirement "Panel header icon buttons share one size" now asserts equal width, height, `border-radius`,
    border widths and border colours on every side. It has two scenarios: desktop, and 768 px or narrower.
  - Current code fails it, so the red test can go red:
    - `.panel-grid-card__refresh-btn` is a pill (`PanelGrid.layout.css`). Fullscreen has no pill override.
    - `IconButton.css` sets `@media (max-width: 768px) { .ui-icon-btn--secondary, .ui-icon-btn--danger { border-color: transparent } }`.
    - The handle keeps `border: 1px solid var(--app-border-subtle)`.
  - D4 picks the bordered treatment. That follows DESIGN.md:560-565 ("on a panel card the header controls ... when shown
    they keep their border"), and the 768 px rule's own comment says it targets phone command-bar chrome. D4 scopes the
    change to `.panel-grid-card__actions`, so other users of the shared primitives are unaffected.
  - Context 3 now states the measured cause as the leading hypothesis, to be confirmed in task 1.3.
- **Round-1 CR2 (SQL tab vs HEL-2010): RESOLVED.**
  - D5 moves `#sql-role-hint` inside the TLS toggle's `.add-source-modal__field`, which is
    `flex column, gap: var(--space-2)` (`AddSourceModal.css:10-14`). It also zeroes the hint's
    `margin: var(--space-2) 0 0` (`:126-130`) in that context. `.sql-tls-warning` has no margin (`SqlTlsWarning.css:2-11`).
  - The resulting gaps:
    - toggle → warning: 8 px.
    - warning → hint: 8 px.
    - toggle → hint with verify on: 8 px.
    - hint → Query: the column gap, once `.sql-tab` gets the flex column and `--space-4`.
  - Those values match `.add-source-modal__form`'s `gap: var(--space-4)` (`AddSourceModal.css:3-8`). The SQL tab renders
    inside that form (`AddSourceModal.tsx`, `add-source-configure-form`), but its own `div.sql-tab` gets no gap from it.
  - The HEL-2010 spec's selectors (`.sql-tab .ui-toggle`, `.sql-tab .sql-tls-warning`, `#sql-role-hint`) still resolve
    after the move.
  - `aria-describedby="sql-role-hint"` on Username and Password references the hint by id, so moving the DOM node
    keeps that relation. D5 says to keep it.
- **Round-1 CR3 (schema editor group): RESOLVED.**
  - Context 2 and D3 now name `DatasetRowGridSections.tsx` and `DatasetRowGrid.css`.
  - The group is defined: "Save schema" plus the whole Rows toolbar (Add row, Refresh, Prev, Next), at `--control-md`.
    "Save schema" is already at that height (`.add-source-modal__btn`, `AddSourceModal.css:212`). The toolbar rule is
    `.dataset-row-grid__toolbar button { height: var(--control-sm) }`, so one rule changes.
  - "Uneven spacing" is defined as the toolbar's `--space-3` against the pager's `--space-2`, unified to `--space-2`.
    The pager's `margin-left: auto` exists and D3 keeps it. The section gap is measured and recorded.
  - The consumer claim holds. `DatasetRowGrid.css` is imported only by `DatasetRowGrid.tsx`, and `DatasetRowGrid` is
    imported only by `SourceDetailPanel.tsx`. The one hit in `FieldDeclarationTable.css` is a comment.
  - The spec scenario asserts equal heights across all five buttons and one gap.
- **Scope and AC coverage (re-checked).**
  - Every ticket example and AC maps to a spec requirement and a task, including the four folded-in HEL-2050 ACs:
    SQL gaps, TLS 8/8, both themes at both widths, and the HEL-2010 spec edit limited to the SQL tab.
  - HEL-2054 and HEL-2051 are listed on the PR, not fixed.
  - The non-goals fence off HEL-2030, HEL-2032 and HEL-2033.
  - There is no API or schema impact.
  - Grep found no TODO, TBD or placeholder text.

### Verdict: CONFIRM

### Non-blocking notes

- D5 calls the HEL-2010 spec's role hint → Query check a "0 px assertion". It is not one: at
  `e2e/hel2010-source-warning-spacing.spec.ts:335-342` it only asserts the value is not NaN. Only host → port
  (`near(fieldPair, 0)`, :327-334) is pinned at 0. Assert the new hint → Query gap in the new HEL-2034 spec, where the
  spec scenario requires it. Keep the HEL-2010 edit to the host → port assertion and its comment, to honour the triage
  ruling "only its SQL-tab 0 px assertions change".
- D4: the header's delete-confirm "x" `IconButton --xs` sits in the same `.panel-grid-card__actions` row. The HEL-579
  comment in `PanelGrid.layout.css` says it is deliberately not circular. Scope the fullscreen pill override to the
  fullscreen button's own class, not `.panel-grid-card__actions .ui-icon-btn`. Per DESIGN.md:565-567, any
  border-colour override must also list `:hover`.
- D2 repeats the "one custom property" sentence twice. This is editorial.
- The four-control border-colour equality may also need the menu trigger's colour token (from `Popover.css`) aligned
  with `--app-border-subtle`. Task 1.3 should record all four computed colours before the fix.
