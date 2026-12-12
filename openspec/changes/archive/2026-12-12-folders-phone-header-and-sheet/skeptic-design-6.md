## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Scope: the uncommitted fold-in revision on HEAD 23ba65c21cbcc02d184092a007412faec0c09bc0. I checked whether
skeptic-design-5's two change requests are addressed, and whether the revision contradicts the live code. I started no
servers, per lane-constraints.md, and kept to that narrow scope.

### What I verified (with evidence)

- **Spawn-cwd guard.** It returned `READY ambient=/home/matt/Development/helio branch=bug/folders-phone-header-sheet/HEL-2078`.
  I read lane-constraints.md and followed it: no .env reads, no servers, no pgrep.
- **CR1 (keep the /sources picker and the move-error row unchanged at 1280px) is addressed.**
  - D9 no longer says "unchanged by construction". It now names the real source of the old padding:
    `.source-list-table td` at SourceListTable.css:40-45, which sets `var(--density-row-pad-y) var(--space-2)` and
    out-ranks `.folder-table__extra-cell` (FolderedTableBodies.css:38-40).
  - Its new `.folder-table__pin--extra` padding is
    `var(--folder-pin-extra-pad-top, 0) var(--folder-pin-pad-x, var(--space-3)) var(--folder-pin-extra-pad-bottom, var(--space-2))`.
    Sources sets both variables to `var(--density-row-pad-y)`, and the scroller already sets `--folder-pin-pad-x: var(--space-2)`
    (css:206-211). The result is density/space-2/density/space-2, the same as the old cell under both Comfortable
    (theme.root.css:109) and Compact (theme.appearance.css:38).
  - `.folder-table__pin--extra` comes after `.folder-table__pin` at equal specificity (css:20-30), so it wins.
  - The cell reset `.folder-table__extra-row > .folder-table__header-cell` (0,2,0, css:14-17) beats `.source-list-table td`
    (0,1,1).
  - Width is unchanged at 1280px. The table is `width: 100%` (css:9-10), and its 840px min-width applies only under
    640px (css:26-30). So the pin's `100cqi` equals the cell width, and the options wrap the same way.
  - On pipelines and connectors the defaults give `0 var(--space-3) var(--space-2)`, which equals the old extra-cell.
    Neither table uses a bare `td` rule: they use `.pipeline-list-table__td` (PipelinesPage.css:30) and
    `.connectors-page__td` (ConnectorsPage.css:112), which the extra-cell does not carry.
  - The 1280px box check (Comfortable and Compact) is in D9 and task 4.4. The mutation "drop the sources variables" is in
    D9 and task 4.6. The folder-level error row restore is noted for the PR.
- **CR2 (44x44 floor) is addressed.** D11 adds `min-width: 44px` next to `min-height: 44px`, inside the same media gate
  and scoped to `.folder-table__pin`. It requires a "Q1" option ≥44px in both dimensions at 390px, and a mutation that
  turns that assertion red (task 4.6). The live code supports this:
  - `.dashboard-list__move` is `display: flex; flex-wrap: wrap; align-items: center` (DashboardList.folders.css:170-176),
    so `min-*` applies to each button.
  - The Cancel button (`.dashboard-list__delete-cancel-btn`, MovePicker.tsx) has `height: 24px`
    (DashboardList.rows.css:94-95). `min-height` overrides `height` under the CSS min/max rules, so the 44px floor holds.
  - D11's comment justifying painted boxes over an expander folds in skeptic-design-5's non-blocking note.
- **No new contradictions.** I checked ticket "Added scope", proposal, D9/D10/D11, tasks group 4, the resource-folders
  Move to requirement and data-pipelines-nav against each other and against FolderedTableBodies.tsx:60-127. They agree.
  `openspec validate folders-phone-header-and-sheet --strict` returns `Change 'folders-phone-header-and-sheet' is valid`.
  Task 4.3 now includes skeptic-design-5's second note (confirm the sheet trigger is reachable before the red run).

### Verdict: CONFIRM

### Non-blocking notes

- Task 4.2's text says "≥44px" but does not name the "Q1" folder. D11 binds it and 4.6 names it, so the executor should
  add "Q1" to the 4.2 fixture.
- D9's sources-variable mutation says "a named check goes red" without naming the check. A before/after bounding box
  cannot itself be a regression test. The executor should name a durable check, for example an e2e at 1280px that
  asserts the picker's top offset inside its row equals `--density-row-pad-y` in both densities, or a CSS lock on the
  two variables, and cite it in the mutation record.
