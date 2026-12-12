## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 10e32a9b9d6a9943898198fbbed1a0f69f525f11 (diff base b0c27d808, resolved live with resolve-review-base.sh).
Evaluator evidence: /home/matt/Development/helio/.concertino/runs/HEL-2078/evidence/.concertino/scratch/HEL-2078/eval1-*.png
(persisted with persist-evidence.sh).

### Phase 1: Spec Review — FAIL

- AC1 ("the folder header and its menu stay reachable without scrolling sideways on every list page") is **not met on
  /pipelines**, and the resource-folders spec delta ("whatever the horizontal scroll position", "SHALL NOT shift
  sideways") is not met either. I measured this in the running app at 390 px in both themes:
  - `main.app-content` is `overflow-x: auto`, and its `scrollWidth` is 783 px (dark) / 791 px (light) against a
    `clientWidth` of 390 px. The 771 px `table.pipeline-list-table` leaks through `.pipeline-list-table__scroll`, which is
    `position: static`, so the page itself scrolls sideways by 393–401 px.
  - The table scroller has `overscroll-behavior-x: auto`. A swipe that reaches the table's right end therefore carries on
    and scrolls `main`. With `main` scrolled to its end, the "Finance folder actions" trigger is at x = -67 (dark) /
    -75 (light): the whole page is off-screen and blank (eval1-pipelines-390-{dark,light}-main-scrolled.png). Getting the
    menu back takes a sideways scroll.
  - The executor's e2e exempts exactly this case (`if (path !== "pipelines") expect(pageOverflow.main).toBe(0)`), so the
    suite certifies an AC the page does not meet. The overflow was there before this branch, but the AC is about where
    the header ends up, not about who caused the overflow. The same fix this change already applied to sources
    (`position: relative` on the scroller) fixes it. I confirmed this with a live probe: with `position: relative` set on
    `.pipeline-list-table__scroll`, `main.scrollWidth` drops from 783 to 390 (= clientWidth), and the trigger stays at
    x = 326 at the table's scroll end.
- Desktop parity: the sources table's new `min-width: 840px` changes row rendering, beyond the folder header, at the
  supported widths where the sources scroller is narrower than 840 px. The 1280 px case is unchanged; see Phase 3.
- AC2 (phone sheet shows folders): met. The dashboards, sources and pipelines sheets are grouped by the caller's
  folders, with session-scoped reveal, the footer once, the EmptyState taking precedence and an inline error. Grantee
  scoping is by construction and covered by e2e.
- AC3 red-first: genuine (see Phase 2, item 3).
- Tasks: all ticked, and each matches the diff. No backend or API change. No scope creep, apart from the sources
  min-width item above. No workflow-state CONSTRAINTS (empty).

### Phase 2: Code Review — PASS (with the Phase 1/3 findings as the blocking items)

Gates, run fresh by me in WORKTREE_PATH after `npm ci`:
- `npm run lint`: clean. `npm run format:check`: clean. `npm run typecheck`: clean.
- `npm test`: root 130 suites / 1339 tests passed; frontend 1179 suites / 12022 tests passed.
- `npm --prefix frontend run build`: succeeded.
- (Disclosure: I piped lint, test and build output through `tail` to read the summaries. The summary lines are quoted
  unfiltered. My e2e and mutation runs below were not filtered except where noted.)

Code: `MobileNavSheetRow` extraction is DOM-identical to the removed JSX. `MobileNavSheet.tsx` shrank. `usePickerFolders`
reads both slices through selectors and dispatches exactly one fetch, gated on phone width and picker kind. The toggle
reuses the side lists' saving thunks, and the rejection payloads (a string for both thunks) are handled. The
unresolved-filing rule is reimplemented and tested. The pin CSS uses tokens and var fallbacks, and every new file is
under 400 lines. No `any`, no dead code.

Specific checks requested by the orchestrator:
1. Pipelines page overflow: FAIL, see Phase 1.
2. Sources `min-width: 840px` and `position: relative`: see Phase 3.
3. Red-first: genuine. red-e2e.json (started 07:40:45Z, before the before-* screenshots at 07:43Z and the after-*
   ones at 08:09Z) records 25 failed and 6 passed across the three new specs. The failure messages match the base
   geometry (triggers at x = 758/892 against a scroller ending at 366) and jest's `Cannot find module
   './usePickerFolders'` / `ENOENT MobileNavSheetFolders.css`, which can only happen before implementation. The 6 passes
   are the stated guards. The PR must state, per C12, that the hook refused the red commit.
4. The executor's early pipes/redirects breach: no evidence I relied on is affected. The executor's artifacts are whole
   Playwright JSON reporter files (red/final/regression), not filtered output. Every verdict-bearing result in this
   report comes from my own fresh runs.
5. Mutations: I spot-checked three in a throwaway detached worktree, which I have since removed:
   (a) drop `secondaryAction` from the grouped branch: RED, "keeps the Share secondary action on a grouped row without
   selecting it" (1 failed / 16 passed);
   (b) remove the `if (!phone) return` fetch gate: RED, 3 of 17 usePickerFolders tests failed;
   (c) an extra one of my own: drop `folderIds.has(folderId)` (the unresolved-filing rule): RED, 1 failed / 33 passed.
   Each matches or supports evidence/mutations.txt.
6. Grantee scoping: `hel2078-phone-sheet-folders` "a grantee's sheet shows only their own folders, with the Shared
   subtitle" passed in my run. It files the shared pipeline into the owner's folder, asserts the grantee's sheet shows
   their own "Shared work" folder with the Shared subtitle, and asserts the owner's folder name is absent. 1280 px
   request set: `hel2078-desktop-unchanged` passed and logged exactly `GET /api/dashboard-folders` on /dashboards and
   `GET /api/pipeline-folders` on /pipelines. On a phone /pipelines only `GET /api/pipeline-folders` is requested.
   Touch targets (DESIGN.md §3): the bisected hit extents measure 44.5 x 44.5 for the triggers and 44.5 tall for the
   toggles at 390 px on all three tables, and at 1024 px coarse on the side lists. The delete confirm and cancel buttons
   and the rename input measure 44 px. The sheet folder header is 44 px.

### Phase 3: UI Review — FAIL

My e2e run (DEV_PORT 7510, lane DB, 2 workers): hel2078-folder-header-pinned, hel2078-phone-sheet-folders,
hel2078-desktop-unchanged and hel1668-phone-sheet: **46 passed, 0 failed**.

- /pipelines at 390 px, both themes: the page scrolls sideways and takes the folder header off-screen (Phase 1).
- Sources table outside the folder header (orchestrator point 2):
  - 1280 px: unchanged. I byte-compared the executor's before/after-1280 screenshots: sources (overview and side list,
    both themes) and pipelines are identical. In connectors-dark the 141 differing pixels are only the "4/5 seconds
    ago" timestamp text (eval1-conn-dark-crop.png). The dashboards and pipelines side lists differ by 3–7 pixels in one
    tiny spot each, which is noise.
  - **768 px and 1100 px: changed.** The sources scroller is 720 px wide at 768 and 748 px at 1100, so the new
    `min-width: 840px` makes the table scroll by about 92–120 px where it used to nearly fit. At 768 px the first row's
    "Move to" button sat fully inside the scroller (x 637–700, scroller right edge 744) and now sits at x 738–801,
    off-screen until you scroll sideways. At 1100 px the actions column shows only "Mov" instead of "Move to"
    (eval1-sources-1100-light-after.png vs eval1-sources-1100-light-base-approx.png). The "base-approx" image is the same
    page with only this commit's two layout-affecting sources rules (`min-width` and `position`) undone in the browser,
    not a checkout of base. The rule's own comment says it has "No effect when the wrapper is wider (1280 px)". That is
    true at 1280 but not at the other supported widths, and nothing in the evidence covers 768 or 1100.
- The phone sheet grouped correctly in the running app (pipelines, light: the Finance folder with its count, then
  Unfiled, with New pipeline at the top). No console errors from the change. The one console error seen was a 404 on
  `/api/pipelines/:id/schedule` for a pipeline with no schedule, which already happens on main.
- The folder header stays put at both table scroll ends on sources and connectors. Pipelines has the page-level caveat
  above.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/pipelines/ui/PipelineListTable.css` (`.pipeline-list-table__scroll`): add `position: relative`
   with the same comment as SourceListTable.css:104-110, so the table stops leaking into `main`. Then in
   `e2e/hel2078-folder-header-pinned.spec.ts` (the `if (path !== "pipelines")` line and its comment above it), assert
   `pageOverflow.main` is 0 on all three pages. Re-check pipelines at 1280 px against the before-1280 screenshots, and
   re-run `hel2035-resource-folders-layout` and `hel2077-shared-pipeline-lists`. Live probe: this one property brings
   `main.scrollWidth` from 783 to 390 at 390 px.
2. `frontend/src/features/sources/ui/SourceListTable.css:303` (`min-width: 840px` on `.source-list-table`): stop it
   changing non-folder rows at 768 and 1100 px. One option is to scope it to `@media (max-width: 767px)`, the phone shell,
   where the folder header actually needs it. Another is to show with before/after evidence at 768 and 1100 in both
   themes that the row actions are no less reachable than on base. Then fix the comment's "No effect when the wrapper is
   wider" claim to match. If you scope it, keep the FolderedTableBodies.css.test.ts lock in step and confirm the 390 px
   pin tests still pass.
3. Add 768 px and 1100 px sources-page screenshots, or a row-actions measurement, to the evidence, so "1280 px
   unchanged" is not the only desktop parity claim.

### Non-blocking Suggestions
- Opening the pipelines sheet straight after a cold deep link to `/pipelines/:id` at 390 px showed the "Build your first
  pipeline" EmptyState although the user has two pipelines. Opened from /pipelines, it grouped correctly. This is
  probably a list-load timing issue that already exists on main (the `usePickerSelection` items, which this change does
  not touch), but it would be worth a quick check on main and, if so, reporting it as a follow-up.
- The PR body should state that the red run lives in `red-run-before-implementation.txt` because the pre-commit hook
  refused the red commit (C12).
