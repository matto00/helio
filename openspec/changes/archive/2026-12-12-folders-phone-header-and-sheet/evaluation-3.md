## Evaluation Report — Cycle 3, fold-in (evaluation-3.md)

Reviewed HEAD `1a9e7ad00e1e4a9eda4ef95155e17d41460a7c49` (merge 5c73ae5ea, red 2a5ab5484, implementation 1a9e7ad00).
Scope: ticket.md "Added scope", design.md D9/D10/D11, tasks.md group 4, the new requirements in
specs/resource-folders/spec.md and specs/data-pipelines-nav/spec.md, plus regression of everything that passed in cycle 2.
Lane constraints followed. No pipes or redirects on test runs. The lane DB helio_hel2078 was used. My test user was
deleted by exact id, and every server and scratch worktree I started was stopped or removed.

### Phase 1: Spec Review — PASS
Issues: none.
- **D9:** the MovePicker row and the item move-error row are wrapped in
  `folder-table__header-cell > .folder-table__pin.folder-table__pin--extra` (FolderedTableBodies.tsx:64-88). The dead
  `.folder-table__extra-cell` rule was removed. The sources scroller sets the `--folder-pin-extra-pad-*` variables to the
  density row padding.
- **D11:** the 44x44 floor applies only to `.folder-table__pin .dashboard-list__move` options and Cancel, gated on
  `(max-width: 768px), (pointer: coarse)`. Side-list pickers (`ResourceContextList`, `DashboardListRow`) are not touched.
- **D10:** `usePickerCollectionLoad` (25 lines) dispatches `fetchPipelines` only at phone width, only on the pipelines
  picker and only when the status is `idle`. It is mounted from MobileShell.
- Tasks 4.x are all checked and match the diff. The merge 5c73ae5ea touched no branch file.
- The HEL-2097 baseline is stated accurately (design.md:124-127). All three table pickers are now on screen at 390 px
  and sit below the row, pinned to the scroller's left, not next to the scrolled-away trigger. Side-list pickers are
  unchanged.
- HEL-2079 is unaffected: the diff has no focus code.

### Phase 2: Code Review — PASS
Fresh gates on HEAD, run in the lane worktree after `npm ci`:
- `npm run lint`: clean.
- `npm run format:check`: clean.
- typecheck: clean.
- Frontend jest: 1183 suites / 12060 tests passed.
- Root jest: 130 suites / 1339 tests passed.
- `npm --prefix frontend run build`: OK (chunk-size warning only).

**Red run (point 4): genuine.** I checked out 2a5ab5484 (5c73ae5ea plus tests only) as a detached worktree, served it
with start-servers.sh, and confirmed the served FolderedTableBodies.tsx came from that checkout. The fold-in specs
gave **7 failed, 4 passed**, matching red-run-fold-ins-before-implementation.txt:
- The six 390 px picker tests fail with "Raw left edge" at negative x.
- The 390 deep link makes 0 list requests and the sheet shows "Build your first pipeline".
- The 4th pass is the sources-at-390 guard, which was added after the red commit.

**Mutations (point 5):** I spot-checked three of the four, each in a throwaway detached worktree at HEAD (now removed).
All three go red as claimed.
- #1, drop the MovePicker pin: FolderedTableBodies.test "pins an item's Move to picker row" fails.
- #3, drop the sources extra-pad variables: FolderedTableBodies.css.test "gives the sources scroller the row padding..."
  fails.
- #4, remove the deep-link dispatch: usePickerCollectionLoad.test "requests the pipelines list once..." fails with 0
  calls.

**File sizes (point 6):** every changed file is well under 400 lines. The largest are FolderedTableBodies.tsx at 157
lines and the move-picker spec at 211 lines.

Code quality:
- Tokens only; no magic values beyond the DESIGN.md §3 44 px floor.
- The hook is minimal and typed.
- The tests are meaningful and were shown to fail under mutation.

### Phase 3: UI Review — PASS
**e2e on HEAD: 92/92 passed, 2 workers.** The run covered:
- the fold-in specs (move-picker-pinned, deeplink-pipelines-list);
- every earlier hel2078 spec (folder-header-pinned, phone-sheet-folders, desktop-unchanged, overview-widths);
- the regression specs hel1668-phone-sheet, hel2035-resource-folders-layout, hel2035-resource-folders and
  hel2077-shared-pipeline-lists.

**Point 1, 390 px, coarse pointer, both themes:**
- On sources, pipelines and connectors, every option (Raw, Finance, **Q1**, Unfiled) and Cancel is at least 44x44.
  "Q1" and "Raw" measure 44.0x44.0.
- Every control is inside the scroller (24..366) and the viewport, at x = 40..316 with the table scrolled to its end.
- Filing into Finance works on all six runs.

**Point 2, 1280 px, fine pointer:** I measured pre-fix (2a5ab5484, served) against HEAD in the MCP browser with the
same user and fixture. In all six cases (sources, pipelines and connectors, each in Comfortable and Compact), the row,
picker group and every control rect is **identical number for number**. Examples:
- sources comfortable: group 336,369 912x56; Raw 344,392 41.7x25.
- sources compact: group 336,317 912x56.

The spec's own guard logs the same values: top 8.5 / height 56 comfortable, 4.5 / 56 compact. Side-list pickers are
untouched in code. The item move-error row uses the identical wrapper and padding, so its geometry matches by
construction; I did not force a failed move to measure it. Evidence:
`/home/matt/Development/helio/.concertino/runs/HEL-2078/evidence/.concertino/scratch/HEL-2078/eval3-picker-1280.txt`.

**Point 3, HEL-2095:**
- **1280 px cold deep link:** I navigated a fresh page straight to /pipelines/:id. The side list shows owned pipelines
  and folders, with exactly one `GET /api/pipelines?include=shared`. On pre-fix code, the e2e 1280 guard passed too
  (1 request; "Shared pipe" is listed). So the desktop half does not reproduce, and a guard test is the right coverage.
- **390 px cold deep link on HEAD:** e2e logs 1 list request, and the sheet lists "Shared pipe / Shared / Ops pipeline /
  Revenue pipeline", owned and shared. My own cold deep link also gave 1 request and the sheet listed the folders and
  pipelines.
- **No duplicate when already loaded:** I loaded /pipelines (1 list request), then navigated in-app to a detail page and
  opened the sheet at 390 px. No further `GET /api/pipelines` request was made; the requests after that were only the
  detail routes.

**Point 6:** nothing from cycle 2 regressed. Overview widths show page overflow doc=0 main=0 at 390/700/768/1100/1280,
both themes. Header boxes at 1280 are unchanged, and the phone-sheet folders still work.

**Point 7:** HEL-2079 is unaffected, because no focus behaviour changed. The HEL-2097 baseline is stated accurately (see
Phase 1).

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- The 390 px deep-link e2e logs the list request count but does not assert it is exactly 1. An
  `expect(count).toBe(1)` would lock the no-duplicate property that I verified by hand. The jest tests already cover
  "no dispatch when loading or succeeded".
