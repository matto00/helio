## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 9d52c0a11191182a667037f070879bdd25ddfb36 against the live-resolved base
5e4b57e256849b9204156b3fd07436c38281a552 (`resolve-review-base.sh`, exit 0).

### What I verified (with evidence)

**Gates and the red run**
- I ran all 5 specs myself on the lane servers (7466/10373, `helio_hel2034`, 2 workers):
  - `e2e/hel2034-{steps-lane-clearance,button-groups,panel-header-box,add-source-spacing}.spec.ts`
  - `e2e/hel2010-source-warning-spacing.spec.ts`
  - Result: **17 passed (3.4m)**.
- Logged measurements from that run:
  - Lanes clear by 8 px at depth 1 and 2. Desktop: line right 341, label/row left 349; depth 2: lines [370, 341], left 378. Phone: 37 → 45 and [70, 37] → 78.
  - Toolbar: Save schema / Add row / Refresh / Prev / Next are all 32 px. Gaps are [8, 8, 8]. Schema → Rows section gap is 12.
  - SQL row: Infer starts at 391 = the fields' left edge; Create ends at 889 = the fields' right edge.
  - Header: all four controls are 24x24, 9999px radius, with equal border widths and colours, light and dark, in view and edit mode.
  - Modal rhythm: 16/16/8 for all seven source types, both viewports, both themes.
  - Dataset action cell: `table-cell`, and its centre equals the input centre (526/526, and 506.5/506.5 on phone).
  - HEL-2010: TLS spacing 8/8, the confirm row 12, host → port 16, role hint → Query 16.
- The red is real. Commit 9c625b33a holds only the specs, the helper and the artifacts, with no frontend file. `red-run-1.txt` records each failure for its measured reason.
- I ran my own mutation in the live app: injecting `.spine-lane--sub{margin-left:var(--space-5)}` turned minGap 8 → -1 at both depths, and removing it restored 8.

**ACs traced**
1. **Steps list:** `PipelineSpine.layout.css`. One `--spine-line-x`/`--spine-line-w` pair sets the line, and the branch indent is derived from it. The phone sets the same property (`PipelineMobile.layout.css`).
   - Running app at 1280 light: the selected depth-2 row and a hovered depth-1 row are both shaded clear of the trunk line, and the lane labels clear it too (`skeptic-steps-1280-light-hover.png`, persisted ref below).
   - At 390 in light and dark, the lane labels and rows clear every ancestor line.
2. **Schema editor:** `DatasetRowGrid.css` sets `--control-md` and one `--space-2` gap. `SourceDetailPanel.css` gives the Rows section a `--space-3` top margin. Checked in the running app at 1280 dark and 390 light.
3. **Panel header:** the fullscreen button gets the pill rule in `PanelGrid.layout.css`, scoped to its own class (not the HEL-579 delete-confirm "x").
4. **Add-source modal:**
   - The `.add-source-modal__stack` wrapper gives the dataset, text, PDF and image variants the same field gap.
   - The hint sits 16 px below the chips.
   - In `FieldDeclarationTable.tsx`, the flex now lives on an inner div, so the `td` stays a table cell.
5. **SQL form:**
   - `.sql-tab` is a flex column with `--space-4`.
   - The role note moved inside the TLS group; its `aria-describedby` on Username and Password still resolves (the spec asserts it).
   - The `--between` modifier now has a rule. Viewed live: the buttons are flush with the field edges.
6. **Ingestion method:** 16 px below the chips. Base vs after compared in dark: `before-6-modal-text-dark.png` vs `after-4-modal-desktop-TextMarkdown-dark.png`.

**HEL-2050 fold-in:** in `hel2010-source-warning-spacing.spec.ts` only the host → port assertion changed (0 → 16) and its comment. The other assertions are byte-identical and pass.

**Executor's 768 px spec edit**
- In the running app at 768 the dashboard renders the phone card: 0 `.panel-grid-card__actions`, 0 refresh, 0 fullscreen. The only control is an info icon.
- So the scenario is vacuous, and the spec text says so honestly.
- The spec also asserts `present === 0`, so a future layout that shows header controls at 768 fails loudly. I accept the edit.

**Sibling audit honesty**
- The three "LISTED" items are true:
  - The CSV hint at 24 px follows from the CSS: an 8 px `margin-top` plus the 16 px gap.
  - The dataset field table at 390 was already squeezed and clipped at base. Compared `before-` vs `after-4-modal-dataset-fields-phone-light.png`: identical squeeze, the remove "x" is clipped in both, and this change makes it no worse.
  - The `--control-sm`/`--control-md` CSS list is explicitly labelled grep-only and unreviewed.
- HEL-2054 and HEL-2051 are listed as the owner ruled.

**Design judgment (DESIGN.md tokens, cohesion, light/dark):** every new value is a `--space-*`/`--control-*` token. No new token was added, and no shared `Modal.css` changed. Light and dark are at parity in the screenshots from my run. The changes read as cohesive with sibling forms and panels.

**Cleanup:**
- I deleted my throwaway user `db84065d-2557-43eb-9c56-d4c3e50f538b` by exact id and email (`buildUserDeleteSql`). Count afterwards: 0.
- I stopped the servers with `stop-servers.sh` (STOPPED 7466,10373).

### Verdict: REFUTE

The code ships as far as behaviour and visual judgment go. The ticket's first AC fails on its evidence clause: "Each example above is fixed, with before and after screenshots in light and dark."

### Change Requests

1. **Example 5b has no screenshot of the Infer / Test / Create row.** This is "the Infer / Test / Create buttons are not aligned to the form's edges".
   - None of the before/after SQL images in `.concertino/runs/HEL-2034/evidence/` shows that row:
     - `before-5-sql-actions-{light,dark}.png` and `after-5-sql-actions-{light,dark}.png`
     - `before-/after-5-modal-sql-desktop-*`
     - `before-5-modal-sql-light.png`
   - All of them are scrolled to the top of the modal and end at the password or Query field.
   - The `5-sql-actions` shot in `e2e/hel2034-button-groups.spec.ts` is taken without scrolling the row into view.
   - **Fix:**
     - Scroll `.sql-tab .add-source-modal__actions` into view (or screenshot that element plus the field above it) before the shot.
     - Recapture the after pair in light and dark.
     - Capture the before pair on base 5e4b57e25 in light and dark (Infer starting at 489, right-aligned).
     - Update design.md's evidence list.
   - For reference, my after shot (light) shows the row flush at 391/889: persisted ref below.
2. **The phone steps-list evidence does not show the steps list.** `before-1-steps-phone-{light,dark}.png` and `after-1-steps-phone-{light,dark}.png` show the "Edit step" sheet covering the list, because the spec selected the depth-2 step and the phone opens it as a sheet. design.md says these are the 390 px evidence for example 1.
   - **Fix:** capture the 390 px shots with no step open (or after closing the sheet), so the lane labels and lines are visible, in light and dark, before and after.
   - Or drop the "desktop and phone" claim for example 1 from design.md.

### Non-blocking notes
- **The fix costs width.** Branch lanes now indent 9 px more per depth, so in the default desktop pane the selected depth-2 row's title truncates ("Limit r…"); at base it read "Limit rows" in full. This is inherent to clearing the line at that pane width, and HEL-2033 owns pane sizing. It is worth one line on the PR.
- **The spec over-states the action row.** It says the modal's action row aligns "its outer buttons with the left and right edges" for every type. The Cancel / Create footers of the dataset, text, PDF and image forms are right-aligned by design, and the test asserts only the right edge. Consider rewording on archive.
- **Unchecked focus/hover tint.** The "REST API" chip shows a tint in the after SQL shots (`after-5-sql-actions-*`), which looks like focus or hover after a modal reopen. It is not caused by this diff, but I did not verify it.

### Evidence refs (persisted)
- `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/e2e-evidence/HEL-2034/skeptic-after-5-sql-action-row-light.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/e2e-evidence/HEL-2034/skeptic-steps-1280-light-hover.png`

No claim here rests on mtime ordering. Before/after judgments come from image content and the measured numbers.
