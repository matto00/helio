## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: 6632132da784a89fe1192757ae13fc19c8f541d9. The diff base was resolved live with `resolve-review-base.sh` (exit 0) as 16c120c7d18db3c55b82d76187cd6ad117dff7b4, which is origin/main after HEL-2120.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/meta-row-failed-panel-count/HEL-2121`.
- **The merge did not change the fix.** `git diff --stat 86977556b HEAD -- frontend` and `git diff --stat e850b6dd7 16c120c7d -- frontend` are the same two files, `App.canvas.test.ts` (+4) and `App.dashboardCanvas.css` (+31/-17). So the merge brought in exactly HEL-2120's frontend delta and nothing else. The branch diff against the live base has three frontend files: `DashboardMetaRow.tsx` (+8), `DashboardMetaFacts.tsx` (+6/-3) and the new `DashboardMetaRow.loadStates.test.tsx` (131 lines). The rest of the diff is openspec artifacts. I read all three files in full.
- **No other place leaks the count.** `grep` across `frontend/src` (tests excluded) finds `panelCountText` used only in `DashboardMetaFacts.tsx:49`, and `DashboardMetaFacts` rendered only from `DashboardMetaRow.tsx:136`. `DashboardRefreshLine` imports only `VIEW_ONLY_TEXT`.
- **AC1: no count, in text or tooltip, when the list fails.**
  - `DashboardMetaFacts.tsx:49` sets `countText` to null when `showCount` is false.
  - `:60` turns an empty `title` into `undefined`.
  - `:67` renders the count span only when `countText` is not null.
  - The selector at `DashboardMetaRow.tsx:75-79` is scoped to `loadedDashboardId === selectedDashboardId`.
  - Live check on :7553 (lane DB helio_hel2121) used my own headless Chromium script, `.concertino/scratch/HEL-2121/skf2-check.cjs`. The board had 3 real text panels and a strong 3-stop gradient canvas. With only its `GET /api/dashboards/<id>/panels` forced to 500, the facts read `""`, had no `title` attribute and had 0 child elements. The row stayed 48 px high with no overflow, and the "Failed to load panels." banner with Retry was shown. Light and dark gave the same result.
- **AC2: the test is red on the current code.** I reproduced this on the NEW base, not the old one. I made a detached scratch worktree at 16c120c7d and added only the new test file. Running it gave `Tests: 5 failed, 2 passed, 7 total`, and every failure received `<span class="dashboard-meta-row__fact">0 panels</span>`. The 2 tests that pass on base are the empty-success and loading pins. Copying the HEAD versions of the two source files into the same scratch copy gave `7 passed`.
- **Mutation (my own run).** I changed the title join in the scratch copy to keep `panelCountText(meta.panelCount)` while the count span stays hidden. The result was `3 failed, 4 passed`, which matches mutations.txt C. Round 1 already reproduced mutations A and B, and the fix files are byte-identical since then. I removed the scratch worktree afterwards (`git worktree list | grep -c skf2` → 0).
- **The driver's three states, all checked live on a gradient canvas in both themes:**
  - **Failed:** no count, as described above.
  - **Real empty:** facts `"0 panels"`, title `"0 panels"`, and the HEL-2120 plated "No panels yet" empty state below it.
  - **Loaded, populated:** `"3 panels"`.
  - **Loading:** pinned unchanged in jest, the "renders the loading frame as before" test. That case is out of scope by the driver brief and is already recorded as a follow-up candidate.
- **Gates on HEAD in WORKTREE_PATH:**
  - jest `dashboardMeta/|App.canvas`: 12 suites, 116 tests, all passed.
  - `eslint --max-warnings=0 src/app/dashboardMeta/`: clean.
  - `npm run typecheck`: clean.
  - `prettier --check src/app/dashboardMeta/`: clean.
  - For the full suite I rely on the evaluator's pasted result in evaluation-2.md (frontend 1209 suites / 12258 tests; root 134 / 1377). The merge brought in only CSS and one CSS test, and my change-area run agrees with that.
- **Debugging law.** The root cause, which I probe-confirmed with the base-code red, is that a rejected `fetchPanels` leaves `items: []`, and `useDashboardMeta` counts `panels.length` from it. The regression test dispatches the real `fetchPanels.pending`/`rejected` actions into a real store, so it exercises the actual reducer path.
- **Design judgment (DESIGN.md, both themes, gradient canvas).** I looked at the screenshots.
  - The meta row keeps its own opaque surface over the gradient: rgb(253,252,250) in light, rgb(26,24,22) in dark.
  - The empty facts slot leaves no stray separator, dot or gap, and Share / Add panel stay right-aligned.
  - HEL-2120's plated error banner sits directly under the row and reads cleanly in both themes.
  - The failure is reported once, in the banner, and the meta row simply stops claiming a count. That is consistent with DESIGN.md's UI state patterns.
  - The populated-OK and real-empty boards are clearly different from the failed one.
  - The diff adds no new tokens, styles or components, so it introduces nothing off-pattern.
- **Console.** The only error was the forced 500, on the failed board. The OK and empty boards had none.
- **Persisted screenshots.** My claims rest on DOM readings taken in the same script run, not on mtimes or order.
  - /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/skf2-populated-failed-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/skf2-populated-failed-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/skf2-populated-ok-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/skf2-empty-dark.png
- **Cleanup.**
  - I created two dashboards and deleted both: DELETE returned 204 and 204.
  - I did not navigate the shared MCP browser. It was on about:blank with no dialog open.
  - Servers were started with start-servers.sh, with the lane DB exported in the same command, and `assert-phase.sh servers` returned PASS. I stopped them with stop-servers.sh (`STOPPED ports=7553,10460`), and `ss` shows both ports free. No background process is left running.

### Verdict: CONFIRM

### Non-blocking notes
- The forced failure also shows "Failed to load panels." as a bottom-right toast, in addition to the banner (both themes). This was already noted by the evaluator and comes from existing code. It is a follow-up candidate for duplicate failure reporting.
- On the failed board, "Edit layout" is also hidden, because the board looks like it has no panels. This is not caused by this diff. It is consistent with hiding a layout control when no grid is loaded.
- The lane DB's eval account still holds dashboards created by earlier agents ("Empty board", "Fail board", "Fail board 2", "Gradient empty C2", "Gradient fail C2"). They are lane-private, but the orchestrator may want them removed before the lane DB is dropped.
- Follow-up candidates that still stand: the loading frame reads "0 panels" (already recorded), and the URL lags behind the selected dashboard after a sidebar switch (pre-existing).
