## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD 50f58e8bf608de76ed6a1f964a00254430d0daf5 against the live-resolved base
5e4b57e256849b9204156b3fd07436c38281a552 (`resolve-review-base.sh`, exit 0). Since round 1 (9d52c0a11) no frontend
file changed: 9d52c0a11..HEAD touches only the two spec shot calls (`hel2034-button-groups.spec.ts` scrolls the SQL
action row into view; `hel2034-steps-lane-clearance.spec.ts` closes the phone sheet and hovers the depth-2 row), design.md,
spec.md and reports.

### What I verified (with evidence)

**Gates, run fresh by me** (lane servers 7466/10373, `helio_hel2034`, 2 workers, `HEL2034_SHOT=skeptic2`):
- `e2e/hel2034-{steps-lane-clearance,button-groups,panel-header-box,add-source-spacing}.spec.ts` +
  `e2e/hel2010-source-warning-spacing.spec.ts`: **17 passed (3.3m)**; the harness deleted its 17 throwaway users.
  Measurements logged: lanes desktop line right 341 → label/row left 349, depth 2 lines [370, 341] → 378; phone
  37 → 45, [70, 37] → 78; label-to-row 4. Toolbar Save/Add row/Refresh/Prev/Next all 32 px, gaps [8, 8, 8], Schema →
  Rows 12. SQL row at 1280: Infer 391 = field left, Create 889 = field right. Header: 4 controls 24x24, 9999px, equal
  border widths/colours light and dark, view and edit; 768: 0 controls. Modal rhythm [16, 16, 8] for all 7 source types,
  both viewports and themes. Dataset action cell `table-cell`, centre = input centre. HEL-2010: TLS 8/8, confirm row 12,
  host → port 16, role hint → Query 16.
- `npm run lint` exit 0; `npm run typecheck` exit 0; prettier `--check` on every changed file: clean; jest
  (`features/sources/ui|tokenAuditSweep|features/pipelines/ui/spine|features/panels/ui/grid`, 3 workers): 114 suites /
  852 tests passed.
- Red: `red-run-1.txt` (commit 9c625b33a, specs only, no frontend file) records each assertion failing for its measured
  reason (-1/-5 px lanes, 28 vs 32, gap 12, radius 6px vs 9999px, 0 px modal gaps, `flex` cell, Infer at 489). Mutation
  list in `green-run-1.txt` covers each rule; round 1's skeptic reproduced the lane mutation live. I accept the red.

**ACs traced** (code unchanged since round 1, re-read in the diff): steps list → `PipelineSpine.layout.css`
`--spine-line-x/--spine-line-w` + derived `.spine-lane--sub` margin, phone override in `PipelineMobile.layout.css`;
schema → `DatasetRowGrid.css` `--control-md`, one `--space-2` gap, `SourceDetailPanel.css` Rows `margin-top`; header →
`PanelGrid.layout.css` fullscreen pill; modal → `.add-source-modal__stack`, `FieldDeclarationTable.tsx` inner flex div;
SQL → `.sql-tab` flex column `--space-4`, role note moved into the TLS group (aria-describedby kept),
`.add-source-modal__actions--between { justify-content: space-between }`; Ingestion method → the stack gap. HEL-2050:
hel2010 spec diff is only the host → port 0 → 16 assertion + comment. HEL-2054/HEL-2051 listed in design.md D6.

**Before/after screenshot coverage** — I opened the images in `.concertino/runs/HEL-2034/evidence/`:
- Ex 1: `before-1-steps-desktop-light` (selected depth-2 row and labels on the line) / `after-1-steps-desktop-light`;
  `before-1-steps-dark` / `after-1-steps-desktop-dark`; `before-/after-1-steps-list-phone-dark` (sheet closed, selected
  depth-2 row, lines visible) — real.
- Ex 2: `before-2-schema-{light,dark}` / `after-2-schema-1280-light`, `after-2-schema-390-dark` — real.
- Ex 3: `before-/after-3-panel-header-dark`, `after-3-panel-header-light` — real (fullscreen square → pill).
- Ex 4: `before-/after-4-modal-dataset-fields-desktop-dark` (0 px name/type/hint gaps → 16) — real.
- Ex 5: `before-/after-5-modal-sql-desktop-dark` (0 px stack → 16), `before-5-sql-actions-dark` (row right-aligned,
  Query touching it) / `after-5-sql-actions-light` (flush 391/889) — real. Round 1 CR 1 is resolved.
- Ex 6: `before-6-modal-text-dark` / `after-4-modal-desktop-TextMarkdown-dark` — real.
- Round 1 CR 2 (phone steps list) is resolved.

**Running app, my own seeded user** (`4302620e-fcee-40f8-87d6-ed232003b831`, deleted by exact id+email via
`deleteUsersAndFolders`/`buildUserDeleteSql`; count afterwards 0):
- Steps list 1280 light, hovered depth-1 row: the hover shade clears the trunk line by 8 px; branch rows render no grip.
  ref `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic2-steps-hover-d1-light.png`
- Steps list 1280 dark, selected depth-2 row: shade and both lane labels clear every ancestor line.
  ref `.../skeptic2-steps-d2-selected-dark.png` (same directory)
- **SQL add-source form at 390 px (light and dark): regression found, see CR 1.**

**Residue:** `git status --short` is empty. `e2e-evidence/` exists but is gitignored (`.gitignore:114`), the
established location the evidence helpers write to (sibling lanes have it too); not tracked residue. My own spec run
added 40 `skeptic2-*` PNGs there (gitignored, removed with the worktree). `test-results/` holds only `.last-run.json`.
Servers stopped (`STOPPED ports=7466,10373`).

### Verdict: REFUTE

### Change Requests

1. **The SQL form's split action row regresses at phone width: "Create source" drops to the leading edge under the
   secondary buttons.** `frontend/src/features/sources/ui/AddSourceModal.css:222`
   (`.add-source-modal__actions--between { justify-content: space-between; }`). At 390 px the row wraps (computed
   `flex-wrap: wrap`); with `space-between`, the lone wrapped primary button sits at the LEFT edge: measured at HEAD
   Infer 40–161, Test 169–308, **Create 40–167** on the second line (field edges 40/350). Base (simulated by restoring
   `justify-content: flex-end` on the same live page) put Create at 223–350, the trailing edge, like every other
   add-source footer at 390 (e.g. `after-4-modal-phone-Manual-dark.png`, Cancel/Next right-aligned). The change
   therefore (a) fails its own spec clause "the SQL form's split action row SHALL align its outer buttons with the left
   and right edges of the form's fields" at phone width — Create no longer reaches the right edge — and (b) moves the
   one primary action to the leading position under its secondaries, off-pattern against the sibling footers. The
   HEL-2050 AC requires the SQL tab to be checked at phone width; `hel2034-button-groups.spec.ts`'s SQL test runs at
   1280 only, so nothing caught it, and no evidence shot covers the 390 px action row.
   Evidence (HEAD, both themes, and the base simulation):
   - `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic2-sql-actions-390-light.png`
   - `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic2-sql-actions-390-dark.png`
   - `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic2-sql-actions-390-dark-basesim.png`
   **Fix (verified live by style injection):** push only the last child right instead of distributing space, e.g.
   `.add-source-modal__actions--between { justify-content: flex-start; } .add-source-modal__actions--between > :last-child { margin-left: auto; }`
   — desktop is unchanged (Infer 391, Create ends 889) and at 390 the group stays at 40 and Create wraps to 223–350,
   flush right. Then: add a 390 px case to the SQL-row test asserting the group's left edge = field left and Create's
   right edge = field right (red on HEAD: Create right 167 vs 350), and capture `before-/after-5-sql-actions-phone-{light,dark}.png`.

### Non-blocking notes
- The fix costs width: a depth-2 step title truncates sooner in the default desktop pane ("Limit r…"); design.md
  already carries the PR note, and pane sizing is HEL-2033's.
- The dataset hint ("Declare the fields…") sits 16 px above the table it introduces as well as 16 px below the chips;
  reads balanced, but it is the field gap rather than the label-to-control gap the spec text describes.
- Example 2's before pair has no 390 px shot (the after has one); not required by the AC (desktop is the named view).

No claim here rests on mtime ordering: every finding is from measured `getBoundingClientRect` values and image content.
