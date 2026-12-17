## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 2616dc881a34e378a6b8ee018cf1c3b1930dd09e against a live-resolved base
(`resolve-review-base.sh` -> 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 = origin/main, nothing to merge).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/drop-deleted-panel-edits/hel-2171`.

### What I verified (with evidence)

**Premise / root cause (re-derived, not taken from the ticket).** At base, `deletePanel.fulfilled`
(`panelsLifecycleCases.ts`) cleared items, interactionState and the cross-filter, but not `pendingPanelUpdates`.
The flush hook sent every pending id to `updatePanelsBatch`. The committed red e2e (`evidence/red-e2e.txt`, commit
988916368, made before the fix commit 8736202cb) shows the batch carrying both ids and answering 404.

**AC1, own delete.** The fix is `panelsLifecycleCases.ts`, `deletePanel.fulfilled`:
`delete state.pendingPanelUpdates[action.payload]`.
- Jest: `panelsSlice.deletedPanelEdits.test.ts` D1 and `PanelGrid.deletedPanelEdits.test.tsx` D1. The batch body is `["B"]`.
- Running app (servers started by me with `start-servers.sh` on lane DB `helio_hel2171`, `assert-phase.sh servers` PASS,
  StrictMode confirmed at `frontend/src/main.tsx:117`). I did it through the MCP browser on :7603: rename Alpha and Beta,
  delete Alpha with its own action, then Save now. The network log shows
  `DELETE /api/panels/54abc8… 204` and then `POST /api/panels/updateBatch 200`. A server read afterwards returns
  `["Beta renamed","Gamma"]`. The panel-list read is `GET …/panels?limit=200 => 200`, so the backend accepts the pinned limit.

**AC2, delete through an applied change set.** Both paths go through `refreshLoadedDashboardPanels` (`patchSetsSlice.ts:234-251`:
mark stale, then `fetchPanels`). The review-page path is `applyPatchSet`/`invalidateAffectedState`. The in-conversation path
(HEL-2043) is `proposalOutcomeListeners.ts:53-56`, where a fresh `patch` outcome adds the loaded dashboard. The fix is
`dropPendingForVanishedPanels` in `fetchPanels.fulfilled`. It is equivalent to `panelsMatchDashboard`
(`panelsSlice.ts:225`) plus a completeness check.
I also checked that a same-dashboard refetch does NOT unmount the grid. `panelListGates.ts:53` shows the skeleton only when
`!panelsMatchDashboard(items, …)`, so the refresh does not fire an unmount flush first.
- Review-page path: `patchSetsSlice.deletedPanelEdits.test.ts` runs the real `applyPatchSet` thunk. I ran this HEAD test
  against the pre-fix code (a scratch `git worktree --detach` at 988916368) and it FAILED (`+ "A"`), so it is red without the fix.
- In-conversation path: no committed test exercises the listener. I wrote a scratch probe at HEAD that dispatches
  `outcomeRecorded` with an applied `patch` outcome through the real app store and listeners. It PASSED. With
  `dropPendingForVanishedPanels` stubbed to a no-op it FAILED (`+ "A"`). The probe file is
  `/home/matt/Development/helio/.concertino/scratch/HEL-2171/skeptic-final/zzSkepticProbe.inConversation.test.ts`. It was
  never in the lane tree, and its scratch worktree has been removed.

**AC3, a failed delete keeps the edits.** `deletePanel.rejected` is unchanged. The D1 test "keeps the staged edit when the
delete fails" checks that both items and pending entries remain. It is a guard: it also passes on base, and the mutation
notes disclose this honestly. That is acceptable because AC3 asks for behaviour to be kept, not fixed.

**AC4, a test fails without the fix.** The red commit 988916368 comes before the fix commit 8736202cb. I ran it independently:
the four new jest files at 988916368 (pre-fix code) gave `Tests: 8 failed, 9 passed, 17 total`. The failures covered D1
(x2), D2 (x2), D3 (x3) and the limit test. The evaluator's M9 matches my own AC2 red. I did not re-run the
mutations.txt M1-M8 rows myself. My pre-fix run covers M1, M2, M4 and M8 in kind.

**D3, recovery after another client's delete (bounds).** `panelBatchFlush.ts`:
- It snapshots `sentAndLoaded` at send time, and only when the items match the sent `dashboardId`.
- It recovers only on `meta.httpStatus === 404`.
- It makes one service read, which does not touch the grid's status.
- A thrown read returns with nothing dropped. A full page (200) returns with nothing dropped.
- It drops only ids that were sent, loaded and missing.
- There is no retry and no loop. The toast payload string is unchanged (`panelContentThunks.ts`).
- Live under StrictMode: I renamed Beta and Gamma, deleted Gamma through the API, then pressed Save now. The log shows
  `updateBatch 404`, then exactly ONE `GET …/panels?limit=200 200`, then the second Save now `updateBatch 200`. The server
  now holds `["Beta twice"]`. The only console error is the browser's own "Failed to load resource 404" line for the failed
  batch. The "Failed to save panel changes." toast appeared once, as designed.
- Jest: 7 D3 cases in `PanelGrid.deletedPanelEdits.test.tsx` cover the non-404 case, a failed read, a full page,
  another dashboard and an unloaded id.

**The edited e2e route stubs still intercept.** I re-ran them on the lane (2 workers, lane DB exported):
- `hel2171-deleted-panel-edits`, `hel1724-panel-stack-ready`, `hel1633-panel-grid-ready` and
  `hel2120-text-contrast-desktop`: `10 passed (1.5m)`.
- One case each of `hel2083-image-tinted-rows` (error plate) and `hel2103-gradient-error-banner`: `2 passed`. These tests
  only pass when the 500 stub fires.
- `hel1724` now asserts `held > 0`.

I also searched `e2e/` for other panel-list matchers that the new `?limit=200` would break:
- `hel2064` already uses `panels*` and `hel2082` already uses the query regex.
- `hel1783` and `support/hel1575-dashboard-tabs.ts` anchor on `pathname`, so they are unaffected.
- The rest are `request.get` reads, not matchers.

**File length (~400 limit).** Base -> head line counts. The largest touched production file is `panelsSlice.ts` at
245 -> 250. The new files are 10, 22 and 57 lines. The largest test file is 349 lines (+1). Nothing crosses 400.
`dashboardsSlice.ts`, `tabs/warm/` and the assistant surfaces are untouched.

**Hooks bypassed with `-n`, re-checked.** On all changed .ts/.tsx files (including e2e):
- `eslint --max-warnings=0`: exit 0.
- `prettier --check`: clean.
- `npm --prefix frontend run typecheck`: exit 0.
- Targeted jest (deletedPanelEdits, fetchPanels.limit, layoutConflict, usePanelUpdatesFlush, panelsSlice*): 16 suites,
  127 tests passed.

I did not run root `eslint .` (search-scope rule) or the full hook suite. For those I rely on the evaluator's evaluation-2
claim (34 steps pass), which matches the driver-confirmed cause.

**Spec delta and tasks.** `specs/panel-write-accumulator/spec.md` matches D1-D3 as implemented. tasks.md has 0 open
boxes. The API contract is unchanged: `limit` is an existing query param, and the backend default `Page.Default.limit = 200`
is confirmed in `backend/src/main/scala/com/helio/domain/model/pagination.scala:11`. There is no migration.

**UI / design judgment.** No view, style or component changed. The only user-visible surface is the existing save
status and toast. A screenshot after the D3 sequence shows nothing off-pattern. There is no light/dark impact, so I did
not do a theme review.

### Verdict: CONFIRM

### Non-blocking notes
- The in-conversation AC2 path is proven only by my scratch probe and by tracing the code to the shared
  `refreshLoadedDashboardPanels`. A committed listener-level test like my probe would pin it against a future change to
  `proposalOutcomeListeners.ts`. This is optional: the funnel it would protect is already covered by the `applyPatchSet` test.
- Accepted D3 gap, observed live: after another client's delete, the dead panel stays on screen with the user's local
  title ("Gamma renamed") until the next refetch, while its staged edit is silently dropped. design.md accepts this.
- `evaluation-2.md` is untracked in the worktree and should be committed with the delivery.
- Residue: my throwaway user `6db02f7b-71d3-4ed3-ad1e-7835c51ddced` (with dashboard `b6dbb483…`) lives only in the lane
  DB `helio_hel2171`, which is dropped at Delivery.
- I stopped the servers with `stop-servers.sh` (`STOPPED ports=7603,10510`, ports free). Both scratch worktrees were
  removed with `git worktree remove`. No watcher is left running.
