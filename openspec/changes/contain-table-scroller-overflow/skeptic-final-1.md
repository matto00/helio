## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 828a2cee97d849469e8e864684259d6ecb0a6883 (merge of origin/main 4255c8995 into 92f210e5d).
Diff base: 4255c89957454ba98fa1f6d4c6bc9efebef93c28, resolved live with resolve-review-base.sh (exit 0).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/contain-list-table-overflow/hel-1026`.

### What I verified (with evidence)

**Diff (ground truth).** `git diff BASE...HEAD`: 43 files. The product change is:
- `position: relative` on ten scrollers: UsageCard, AssistantMarkdown, MarkdownPanel, PanelContent.layout (`.panel-content--table`), LiveOutputColumn, OutputEditorSheet, PipelineSpineLayout (`.spine-body__editor`), AddSourceModal, SourceDetailPanel and DataGrid.frame.
- A new contained `.field-declaration-table__scroll` wrapper in FieldDeclarationTable.tsx/.css. The .tsx change is the wrapper `div` plus re-indentation.
- Comment-only edits in ConnectorsPage.css, PipelineListTable.css and SourceListTable.css.
- New guard files: `test/cssOverflowScrollers.ts`, `shared/ui/tableScrollerContainment.css.test.ts`, `tableScrollerInventory.ts`, `tableRenderSites.ts` and `tableRenderSites.test.ts`.

The change adds no z-index, tokens or colours, and no migration.

**AC1: measure `main.app-content`, not documentElement.** The committed raw measurements exist: `evidence/measurements-list-pages.txt` and `measurements-other-scrollers.txt`. I re-measured independently in the running app, using my own headless Chromium against dev 6458 with the lane DB `helio_hel1026` and StrictMode on (main.tsx:117). The seed had 80+ character names for 4 pipelines, 4 sources and 3 connectors. I read `main.scrollWidth`, `clientWidth` and `scrollLeft` after forcing `scrollLeft = 100000`:
- **Light:** pipelines, sources, connectors and source-detail are flush (sw == cw, scrollLeft 0) at 375, 390, 430 and 1280.
- **Dark:** the same for all four surfaces at 375, 390, 430 and 1280.
- **Field-declaration table:** it is 365 px wide. It scrolls inside its own `position: relative` wrapper (cw 285, 300 and 340 at 375, 390 and 430), and `main` stays flush.
- **Console errors:** 0 in the paced run.

**AC2: containment wherever the mechanism applies.** The probe-confirmed mechanism is recorded in design.md ("Probe-Confirmed Root Cause"). An absolutely positioned `.sr-only` whose containing block lies outside the scroller widens `main`. Hiding only that element takes `main.scrollWidth` from 780 to 390. `overflow-x: hidden` leaves it at 780, and `position: relative` fixes it. All 18 TABLE_SCROLLERS are now contained (the guard is green; see below).

**Blast-radius audit of the new `position: relative` (my own grep).** I checked each touched scroller's absolute descendants:
- **DataGrid:** the pinned-cell `::after` divider and the cell icons are anchored to a sticky or positioned cell. They are unaffected.
- **Select:** the panel is portaled (`createPortal` in shared/ui/Select.tsx), so the new scrollers cannot clip it.
- **AddSourceModal:** the tap-target `::after` is anchored to its own relative button.
- **Spine editor:** I found no absolute descendant anchored outside the editor. The pane-split handle lives in `.spine-body__editor-split`, a separate element.

The executor's before/after shots are byte-identical (`cmp -s`) for the add-source dialog, the source detail page with the grid scrolled, and the pinned/scrolled table panel in dark at 1280 and 390 (`evidence/after-containment.txt` §2). I spot-checked my own screenshots. The source detail page at 1280 in dark shows no visual change. At 390 in light and dark, the schema editor now scrolls inside the card's content edge, as the sibling field table directly above it does.

**AC3: a guard over every shared table call site, failable by mutation.**
- `npx jest --maxWorkers=3 tableScrollerContainment.css.test.ts tableRenderSites.test.ts src/features/sources` passed: 62 suites, 581 tests, exit 0.
- **My own mutation, in memory; no worktree file changed.** The script is `/home/matt/Development/helio/.concertino/scratch/HEL-1026/skeptic-final/mutate.cjs`. It loads the real `discoverScrollers` and `TABLE_SCROLLERS` through typescript.transpileModule. For each of the 18 table scrollers it strips the file's containing `position` declarations. Result: all 18 go `contained=false` (RED), and "not caught: 0". That covers the pipelines, sources and connectors scrollers the spec names, and every other site.
- **Unclassified-scroller mutation (M4) and the static-override hole:** the executor's evidence (`mutations.txt`) and the parser self-tests cover these. I read the discovery code: an unclassified key fails `classifies every discovered scroller`.
- **`tableRenderSites.test.ts`:** it closes the "table with no scroller" gap that cycle 1 missed. Its stated limits are a non-JSX table and an inline-style scroller.
- **e2e mutation (M5):** HEL-2078's spec under M1 goes red (`mutations.txt` §M5, an excerpt that says it is one; the evaluator accepted it).

**AC4: the ConnectorsPage.css comment that stood in for this ticket is removed.** The diff deletes the HEL-1022 paragraph, including "PipelineListTable has the same latent gap, tracked separately". It is replaced by the probe-confirmed mechanism and a pointer to the guard.

**Standing constraint C1 (discovery output is the authoritative inventory).** The guard's own `classifies every discovered scroller` and `no stale entry` tests pass against `discoverAll(frontend/src)`. Each of the 36 non-table entries carries a content-naming reason.

**Gates, run fresh at 828a2cee9 after `nice -n 19 npm ci`.**
- `npm run typecheck`: exit 0.
- `eslint --max-warnings=0` on the 6 changed ts/tsx files: exit 0.
- `prettier --check` on every changed frontend file: "All matched files use Prettier code style!".
- **File length:** FieldDeclarationTable.tsx is 239 lines. Every created file is at most 152 lines.

**`-n` commits.** The root eslint failure is confined to the gitignored rendered `scripts/concertino` files (CON-313, per the driver brief). The evaluator ran the other 32 hook steps green, and I confirmed lint is clean on this diff's own files. Acceptable as disclosed. The PR body must say so.

**Measurement instability (not a finding).** My first unpaced run went blank (an empty body) on about the 14th-17th rapid page load as the same user, in both theme passes. Re-run paced at 5 s per navigation, every surface rendered with 0 console errors. The likely cause is the 120 requests/min per-user API budget. It is unrelated to this CSS diff and did not reproduce under pacing.

**Housekeeping.** The throwaway user `67400070-4f7c-4e9d-8d67-7c1314bf4fe2` was deleted by exact id with `buildUserDeleteSql` on helio_hel1026; a re-count gave 0. The servers were stopped with stop-servers.sh (`STOPPED ports=6458,9365`; ports confirmed free). I did not use the shared Playwright MCP browser: it was on another lane's port, 7611.

**Persisted screenshots:**
- `/home/matt/Development/helio/.concertino/runs/HEL-1026/evidence/.concertino/scratch/HEL-1026/skeptic-final/source-detail-390-light.png`
- `.../skeptic-final/source-detail-390-dark.png`
- `.../skeptic-final/source-detail-1280-dark.png`
- `.../skeptic-final/pipelines-390-dark.png`

### Verdict: CONFIRM

None of the listed open items blocks:
- **after-cycle2.txt item 4:** it is an evidence-narrative error. The product behaviour is better than it claims: the dialog's table now pans in its own wrapper.
- **Inventory order:** cosmetic.
- **Trimmed red frames and the M5 excerpt:** both are labelled, and the evaluator reproduced the full output.
- **Unverified surfaces** (usage card sticky header, assistant and markdown tables, spine cast/rename tables): each gets the same single declaration. Sticky positioning resolves against the nearest scroll container regardless of its `position`. The guard covers each one, and I found no absolute descendant that the new containing block would move.

### Non-blocking notes
- At delivery, correct `evidence/after-cycle2.txt` item 4. The add-source dialog does render FieldDeclarationTable (AddSourceModal → StaticSourceForm.tsx:167).
- The ConnectorsPage.css comment cites `openspec/changes/contain-table-scroller-overflow/evidence/...`. That path moves when the change is archived, so point it at the archived path, or drop the path and keep the guard pointer. It is also 4 lines against D4's "at most two". Cosmetic.
- `stripTsComments` and `rendersTable` are exported from a `.test.ts` file. Moving them next to `tableRenderSites.ts` would be tidier. Optional.
- Known guard limit (MINOR, no ticket needed): containment is checked per file. An override in another stylesheet (for example `.x .ui-data-grid { position: static }`) would not be seen. Today no such rule exists.
- **Follow-up candidate (MINOR):** in the 390 px schema editor, the Name inputs are about 46 px wide ("cus", "am"). The column split is the same as before this change, which only added the wrapper, so it is not this PR's defect.
