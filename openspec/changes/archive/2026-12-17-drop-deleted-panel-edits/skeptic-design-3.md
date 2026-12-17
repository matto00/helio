## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed cold against the worktree at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (= origin/main tip named in the
brief; the change dir is untracked planning only). Earlier skeptic-design-*.md reports not used as authority.

### What I verified (with evidence)

- **Premise (code).** `deletePanel.fulfilled` (`frontend/src/features/panels/state/panelsLifecycleCases.ts:85-97`)
  removes item, `interactionState`, originated cross-filter; never touches `pendingPanelUpdates`. `deletePanel.rejected`
  has no case. `usePanelUpdatesFlush.ts:91-103` sends every pending entry and on any rejection keeps all, so one dead
  id fails every save. Premise holds at this HEAD.
- **D1** is a one-line reducer change; the thunk's epoch early-return still returns the id (`panelThunks.ts:178`), so
  `fulfilled` fires as the design says. `rejected` keeps the edit (AC3). Sound.
- **D2 / AC2.** Both change-set paths converge on `refreshLoadedDashboardPanels` (`patchSetsSlice.ts:234-251`: mark
  stale then `fetchPanels`), called from `invalidateAffectedState` (`patchSetsSlice.ts:226`) and from the conversation
  listener (`assistant/state/proposalOutcomeListeners.ts:56`). `markDashboardPanelsStale` nulls `loadedDashboardId`
  (`panelsLifecycleCases.ts:31-40`), confirming the design's point that a `loadedDashboardId` record is unusable and that
  `panelsMatchDashboard(state.items, arg)` (`panelsSlice.ts:220`) is the right "items belong to this dashboard" test:
  `fetchPanels.pending` does not clear `items`, so in `fulfilled` `state.items` are the pre-fetch items. The rule
  (in pre-fetch items, absent from payload, complete read) never drops an edit staged on another dashboard. Sound.
- **Page-limit mechanism.** Server: `Page.Default = Page(0, 200)`, `MaxLimit = 500`
  (`backend/.../domain/model/pagination.scala`); the panel-list route reads `limit` with that default and clamps to 500
  (`PublicDashboardRoutes.scala:241-247`); `PublicPanelListResolver.panelList` maps `paged.items` 1:1 into the response
  (no filtering, removed-Output panels are marked not dropped), so `payload.length < requested limit` is a valid
  completeness test. Sending `limit=200` keeps today's visible list identical. The constant in its own module avoids
  breaking `jest.mock(panelService, factory)` mocks. Sound.
- **Effect on e2e fixtures (measured, not assumed).** With Playwright-core 1.55.1's own matcher
  (`urlMatches`), `"**/api/dashboards/*/panels"` matches `.../panels` (true) but NOT `.../panels?limit=200` (false);
  the regex `/\/api\/dashboards\/[^/]+\/panels$/` against the full URL also fails. Sites that will stop intercepting:
  `e2e/hel1724-panel-stack-ready.spec.ts:58`, `e2e/hel1633-panel-grid-ready.spec.ts:81` and `:91`,
  `e2e/hel2120-text-contrast-desktop.spec.ts:88`, `e2e/hel2083-image-tinted-rows.spec.ts:148`,
  `e2e/hel2103-gradient-error-banner.spec.ts:47`. Pathname-based matchers (`e2e/support/hel1575-dashboard-tabs.ts:101`,
  `e2e/hel1783-shared-dashboard-tabs.spec.ts:70`, `hel1724:66`) are unaffected; `hel1646:75` already accepts a query.
  Jest `url.endsWith("/panels")` mocks are unaffected if `limit` goes through axios `params` (URL arg unchanged) but a
  `toHaveBeenCalledWith(url)`-style assertion (e.g. `dashboards/services/dashboardScopedServices.missingId.test.ts:66`)
  may need its expectation adjusted. The plan covers this with task 1.3 plus a stop-and-report escape, and none of these
  files is in `dashboards/tabs/warm/` or the assistant surfaces, so editing them is within the plan's constraints.
  Most of these would fail loudly when unhooked (500 stubs no longer fire; hel1633's `waitForRequest` times out); the
  delay-only route in hel1724 could degrade silently. See note 1.
- **D3 (another client's delete).** `updatePanelsBatch` rejects with the plain toast string
  (`panelContentThunks.ts:116-130`), consumed verbatim by `toastListeners.ts:171`; the plan keeps that value and threads
  the 404 separately (RTK `rejectWithValue(value, meta)` supports this). `.unwrap()` discards meta, so reading the
  returned action is required, as the design says. The "which dashboard" question is handled conservatively: the
  pending map is not keyed by dashboard (`panelsSlice.ts:39-57`), the batch may mix dashboards after a failed keyed-unmount
  flush (`usePanelUpdatesFlush.ts:141`), and D3 drops only ids that are in the failed batch AND in items belonging to the
  sent dashboard AND absent from a complete fresh read, so another dashboard's edits are never dropped. Bounded (one
  GET per 404, no retry loop). Option (c) correctly rejected as an API contract change; (b) needs no escalation.
- **StrictMode.** The keyed grid's unmount flush can fire once more under StrictMode's simulated unmount; concurrent
  duplicate recovery reads converge on the same idempotent `delete`, and `clearSentPendingPanelUpdates` is
  deep-equality guarded. The design states the bound and task 3.5 checks it in the running app.
- **Consistency.** spec.md's three drop triggers, completeness rule and eight scenarios match design D1-D3 and tasks
  2.1-2.5 / 3.1-3.3; every AC (own delete, change-set delete, failed delete keeps, red test) maps to a task and a
  scenario. No TODO/TBD. Scope is frontend-only, no migration; file-length constraint and off-limits areas restated
  (D4, task 2.6). File sizes cited (245/152/174) match `wc -l`.

### Verdict: CONFIRM

### Non-blocking notes

1. Task 1.3's acceptance signal should be "each panel-list interception still fires", not only "the spec still
   passes": update the six sites listed above to tolerate the query string (pathname matcher or `(\?.*)?$`, as
   `hel1646:75` does) and show each stub is hit (e.g. the 500 banner appears, hel1633's `waitForRequest` resolves,
   hel1724's held response is observed). Also re-check callers of the same service outside the grid
   (`patchSets/ui/PatchSetReviewPage.tsx:268`, `home/hooks/useShelfContent.ts:107`) for URL-anchored e2e matchers.
2. D3's mixed-dashboard gap could be closed cheaply by snapshotting, at send time, the ids of the batch that are in
   items belonging to the hook's dashboard, instead of reading current items when the 404 lands (warm-tab
   `panelsRestored` replaces items synchronously, making the documented gap a bit more likely). Optional.
3. The 404 save still shows the "Failed to save panel changes." toast even when recovery drops the dead id; the
   next save succeeds. Matches the spec ("failure stays visible"); worth a line in the PR so it is not read as a bug.
