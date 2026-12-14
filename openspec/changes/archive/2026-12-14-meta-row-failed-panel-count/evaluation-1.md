## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 86977556bcc09436a1378d38c54e95e7300768ff (base e850b6dd7959ce2936e8e76b6adf15ef18ea7507, resolved live via resolve-review-base.sh).
Diff: `DashboardMetaFacts.tsx` (+6/-3), `DashboardMetaRow.tsx` (+8), new `DashboardMetaRow.loadStates.test.tsx` (131 lines), planning artifacts and spec delta.

### Phase 1: Spec Review — PASS
- AC1 (no count claimed on a failed list): met. The count span is not rendered and the count is left out of the facts `title`. An empty `title` is omitted, not rendered as `title=""`. No second failure message is added; the banner stays the one failure report (design D1, DESIGN.md section 7).
- AC2 (a test makes the list fail, red on current code): met. I re-derived the red myself. I made a detached worktree at e850b6dd7 under `.concertino/scratch/HEL-2121/`, added only the new test file and ran `npm ci`. The test then gave 5 failed and 2 passed (each failure received `<span class="dashboard-meta-row__fact">0 panels</span>`), which matches red-run.txt. I removed that worktree afterwards (`git worktree list` no longer shows it).
- Driver brief, "test all three states": failed, empty-success ("0 panels") and loading (pinned unchanged) are covered, plus retry-after-failure and the A/B pre-dispatch scope case.
- Spec delta: the MODIFIED requirement carries the full base text (all four existing scenarios kept) and adds four scenarios. It matches what was implemented.
- Scope: only the two components and the test changed. The pure derivation (`dashboardMeta.ts`) is untouched, as design D2 says. `DashboardMetaFacts` has one call site (`DashboardMetaRow.tsx:138`), so the defaulted `showCount` prop cannot change any other caller.
- CONSTRAINTS in workflow-state.md: empty.
- tasks.md: 4.1 (running-app check) and 5.1 (gates) are unticked. The work behind both is done and I verified it independently: my own running-app check below, and my own gate run. Ticking them is bookkeeping for the orchestrator before archive. It is listed as non-blocking, not as a change request. The openspec hygiene check (`node scripts/check-openspec-hygiene.mjs`) passes either way ("openspec/ is clean").

### Phase 2: Code Review — PASS
I ran the gates myself in WORKTREE_PATH (CLEAN_WORKTREE not set):
- `npm run lint`: exit 0 (zero warnings).
- `npm run format:check`: all files pass.
- `npm run typecheck`: clean.
- `npm test` (root jest and frontend jest): exit 0. Root: 134 suites, 1377 tests. Frontend: 1209 suites, 12258 tests, 20 snapshots, all passed.
- `npm --prefix frontend run build`: exit 0.
- Mutations: I re-ran them myself in the scratch copy (main plus the fix patch, never in WORKTREE_PATH):
  - B (drop the `loadedDashboardId` scope) gives 1 failed / 6 passed. The failing test is the A/B pre-dispatch case.
  - C (keep `panelCountText` in the `title` join) gives 3 failed / 4 passed.
  - A (always show the count) is the same as the main red already reproduced (5 failed).
  - With the fix applied the file is 7/7 green.
  - These results match mutations.txt.
- Code quality: the change is minimal and readable. The selector is a boolean (no new reference, so it adds no rerender noise). No `any`, no dead code, no over-engineering. File sizes after the change: `DashboardMetaRow.tsx` 221 lines, `DashboardMetaFacts.tsx` 74 lines, test file 131 lines, all well under the ~400 budget. No inline FQNs. Comments carry the ticket reference and explain why, not what.
- Tests are meaningful. They run against a real store with real `fetchPanels` actions and assert on visible text and on the `title` attribute. The viewer case proves the refresh fact and "View only" survive while the count is absent.

### Phase 3: UI Review — PASS
Servers: I started them with `start-servers.sh` on 7553/10460 against the lane DB helio_hel2121 (`assert-phase.sh servers`: PASS), and stopped them with `stop-servers.sh` (`STOPPED ports=7553,10460`; `ss` confirms both ports are free).

Shared browser: the page started on about:blank with no dialog open. I worked only on :7553 and left the page on about:blank.

Setup: I registered a fresh account (eval-hel2121@example.test) and created two empty dashboards, "Empty board" and "Fail board" (later also "Fail board 2"). To force the failure I patched `XMLHttpRequest.prototype.open` in the page so that only `GET /api/dashboards/<fail id>/panels` was rewritten to a path that 404s. Navigation was client-side so the patch stayed active. A board whose panels were already cached did not refetch, which is why "Fail board 2" was used for the breakpoint checks.

Observed:
- Real empty board: the meta row reads "0 panels" and the facts `title` is "0 panels", in dark and light.
- Failed list: the facts `<p>` is empty, with no `title` attribute. The banner reads "Failed to load panels." with Retry. The row is still 48 px tall, the actions stay right-aligned, and nothing overflows. Checked in dark and light.
- Switching from the failed board to the empty board while the failure stands: "0 panels" (the scope works in the live app).
- Retry after removing the forced failure: the banner clears and the meta row reads "0 panels" with `title` "0 panels".
- Breakpoints, failed state:
  - 1440 px and 1100 px: row height 48, scrollWidth equals clientWidth.
  - 900 px (narrow desktop tier): same, facts empty.
  - 768 px: the phone layout renders (no meta row, banner and Retry visible, no document overflow). The meta row does not exist at phone widths, so the narrowest width is the same layout.
- Console on :7553: only the forced 404s (`/api/__eval_forced_failure__`) and my own first register attempt, which got a 403 because I omitted the CSRF header. No app errors.
- Look against the surrounding chrome: in the failed state the row keeps its surface, border and height, and the empty facts slot leaves no stray separator, dot or gap artifact. The row reads as the toolbar of a board whose content failed, consistent with the tab strip and banner below. Subjective cohesion is left to the skeptic.
- Not exercised live: the viewer variant (it needs a second account and a share). It is covered by the jest viewer case.

Evidence (persisted with persist-evidence.sh):
- /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/eval-empty-dark.png
- /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/eval-failed-dark.png
- /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/eval-empty-light.png
- /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/eval-failed-light.png (captured after the skeleton settled; supersedes the executor's mid-fade failed-light.png)
- /home/matt/Development/helio/.concertino/runs/HEL-2121/evidence/.concertino/scratch/HEL-2121/eval-failed-light-768.png

The claims rest on DOM measurements (textContent, `hasAttribute('title')`, rects) taken in the same evaluate call, not on screenshot ordering or mtimes.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- Tick tasks.md 4.1 and 5.1 before archive. Both are verified done (this report's running-app check and gate run).
- Follow-up candidate, already in FOLLOWUP_CANDIDATES: the loading frame still reads "0 panels" through the same `NO_PANELS` path.
- Follow-up candidate, observed and not caused by this diff: clicking another dashboard in the sidebar updated the page title and tab, but `location.pathname` stayed on the previously opened dashboard's id. The diff touches no routing, so this is pre-existing. It is worth a quick check on main before filing.
- Cosmetic: the new JSDoc on `showCount` (`DashboardMetaFacts.tsx:34`) is 128 characters. Prettier does not wrap comments and CONTRIBUTING.md states no comment width rule, so this is optional.
