## Context

- `pendingPanelUpdates` (`frontend/src/features/panels/state/panelsSlice.ts`) holds staged title/appearance edits
  keyed by panel id. `accumulatePanelUpdate` adds; `clearSentPendingPanelUpdates` removes after a successful batch;
  `resetPanelSaveState` clears on a dashboard switch.
- `deletePanel.fulfilled` (`panelsLifecycleCases.ts:85`) removes the item, its `interactionState` and an originated
  cross-filter, but not its pending entry. `deletePanel.rejected` touches nothing.
- `usePanelUpdatesFlush.ts` sends every pending entry via `updatePanelsBatch` (`POST /api/panels/updateBatch`). On a
  rejection it keeps everything and retries on the next 30 s tick, so one unknown id fails every save forever.
- `fetchPanels.fulfilled` re-overlays pending entries onto the fresh list (HEL-2043) but never prunes them.
- A change set applied in the assistant conversation (HEL-2043, `assistant/state/proposalOutcomeListeners.ts`) does
  not know which edits it held; it calls `refreshLoadedDashboardPanels` (patchSetsSlice.ts), which marks the loaded
  dashboard stale and dispatches `fetchPanels`. The review-page path (`invalidateAffectedState`) does the same. So the
  panel-list read is the one point where both change-set paths learn a panel is gone.
- Backend `updateBatch` answers 404 for the whole batch when any id is unknown or inaccessible (the executor confirms
  whether the batch is atomic, i.e. nothing is written on a 404, from `PanelService.batchUpdate`).

## Goals / Non-Goals

**Goals:** the three AC paths (own delete, change-set delete, failed delete keeps edits) plus a bounded decision for a
panel deleted by another client. **Non-Goals:** see proposal.md; no API contract change, no migration.

## Decisions

**D1. Own delete drops its pending entry.** `deletePanel.fulfilled` also does
`delete state.pendingPanelUpdates[action.payload]`. `rejected` is unchanged, so a failed delete keeps the edit (AC3).
Note the epoch early-return in the thunk still returns the id, so `fulfilled` fires; that is correct (the server
deleted it).

**D2. A complete, same-dashboard panel-list read prunes pending entries for vanished panels** (revised after
skeptic-design-1 CR1/CR2). In `fetchPanels.fulfilled`, drop a pending id only when ALL hold:
- the pre-fetch `state.items` belong to the fetched dashboard, checked with `panelsMatchDashboard(state.items,
  action.meta.arg)` (`panelsSlice.ts:220`). A pre-fetch record of `loadedDashboardId` is NOT usable:
  `markDashboardPanelsStale` nulls it before `fetchPanels.pending` on both change-set refresh paths and after a delete;
- the id was in those pre-fetch items and is not in the payload (an id the client never saw in the loaded list, e.g.
  an edit staged on another dashboard, is never dropped);
- the read is complete. `GET /api/dashboards/:id/panels` is paginated (`PagedResult`, default 200, cap 500, newest
  first; `panelService.fetchPanels` discards `total`). Mechanism (revised after skeptic-design-2 CR3, so the
  service's signature and return type do not change and no existing `fetchPanels` mock needs editing): the service
  sends an explicit `limit` equal to today's server default (200, a named constant in a small module of its own,
  not exported from `panelService.ts`, so factory mocks of that module are unaffected), which keeps what the grid
  shows identical to today; a read is complete when it returns FEWER panels than that limit. A read of exactly the
  limit prunes nothing. Pinning the limit makes the rule independent of a future change to the server default. The
  executor checks e2e/jest fixtures that match the panel-list URL exactly and keeps them passing without editing
  files in `dashboards/tabs/warm/` or the assistant surfaces; if that is impossible, stop and report.
`panelsRestored` (warm restore) takes a cached list through its own reducer and does not prune. This covers AC2 for
both change-set paths with no assistant code change. The AC2 test runs the real sequence (`markDashboardPanelsStale`
then `fetchPanels` through the thunk with a mocked service), not a bare `fulfilled` action.
Known narrow gap (non-blocking): two overlapping fetches of one dashboard returning out of order could let the older
response drop an edit on a panel created after it was requested; needs a reorder plus an edit on a brand-new panel.
Alternative rejected: have the change-set listeners dispatch a "panels removed" action. The conversation outcome does
not say which edits it held (comment in `proposalOutcomeListeners.ts`), so it cannot name the ids.

**D3. Another client's delete (the ticket's open decision).** Options:
- (a) Do nothing: every save on that tab fails until a dashboard switch or reload (and a reload loses the edits).
- (b) Client recovery, no API change (RECOMMENDED): when `updatePanelsBatch` rejects with HTTP 404, read once,
  through the panel service (not `fetchPanels`, so the grid does not go to `loading` or remount), the panel list of
  the dashboard the failed batch was sent for (the flush hook's own `dashboardId` captured when the batch was sent,
  NOT whatever dashboard is loaded when the 404 lands: `PanelGrid` is keyed by dashboard id and staged edits of the
  previous dashboard survive a failed unmount flush). Then dispatch one reducer that drops a pending id only when
  ALL hold (revised after skeptic-design-1 CR3): it was in the failed batch; it is in the current `items` and those
  items belong to that dashboard (`panelsMatchDashboard`); it is absent from the fresh list; and the fresh read is
  complete (fewer panels than the pinned limit, as D2). If the recovery read fails, or nothing qualifies, drop
  nothing (the failure stays visible; no loop). The flush's `.unwrap()` discards rejection metadata, so the 404 is
  read from the returned action (e.g. `updatePanelsBatch.rejected.match(action)` plus its meta/payload field), not
  from the unwrapped error. The next tick or Save now sends the rest. At most one extra read per
  failed 404 save. The rejection value stays the plain string used as the toast text ("Failed to save panel
  changes."); the 404 status travels separately (e.g. thunk `meta`/a typed rejection field) with the smallest change.
  A panel another client deleted stays on screen until the next refetch (accepted). Known gap (accepted, narrow):
  another client deletes a panel on X, the user switches to Y before the next save, and Y's list replaces the items
  before the recovery read runs; X's dead id is then not in the loaded items, is never dropped, and saves fail until
  a reload. StrictMode may add at most one extra flush and recovery read on a grid mount with staged edits.
- (c) Server skips unknown ids and answers 200 with the panels it updated: changes the `updateBatch` contract
  (schema, skill doc, other callers such as helio-mcp). Rejected as an API contract change; would need escalation.
Decision: (b). The design skeptic judges (b) vs (a). (c) is out of scope.
The 404 status must be readable from the thunk's rejection; the executor confirms how `updatePanelsBatch` rejects
(rejectWithValue shape) and threads the status through with the smallest change.

**D4. Where code lands, and file length.** Reducers in `panelsSlice.ts` (245 lines) / `panelsLifecycleCases.ts`
(152); the D3 recovery as a small helper next to the flush hook (`usePanelUpdatesFlush.ts`, 174 lines). No file may
pass ~400 lines; split in this PR if one would. No change to `dashboardsSlice.ts` (exactly 400 lines) or to
`frontend/src/features/dashboards/tabs/warm/` (HEL-2172's area) or the assistant surfaces (HEL-1875's area).

**D5. Proof.** Red first, committed as raw output (.txt) before any implementation:
- jest: D1 through the `deletePanel` thunk (fulfilled drops, rejected keeps); D2 through the real
  `markDashboardPanelsStale` then `fetchPanels` thunk sequence with a mocked service (prune on a complete read; no
  prune for an id never in the loaded list, for a read of exactly the limit, or on warm restore); D3 (404 + complete
  fresh list drops only the vanished sent id; other-dashboard and unsent ids kept; failed recovery read keeps all;
  nothing vanished keeps all); and a flush-level test: stage A and B, delete A, flush, assert the batch request body
  carries only B. Mutations: revert each fix line and show the matching test goes red.
- e2e Playwright spec (new, fast, per-test user, lane DB): stage titles on A and B, delete A via its own action, Save
  now, assert the request body lacks A and answers 200, reload, B shows the new title. Run in the real app (StrictMode
  on). The change-set path is proven at jest level via the mark-stale-then-fetch sequence without A (the e2e would need a
  model key); the executor may add an e2e that applies a stored patch set if the existing e2e helpers make that cheap.

## Risks / Trade-offs

- D2/D3 pruning on a partial list read would drop a live panel's edit; both prune only on a complete read.
- A dropped staged edit is silent: correct for a deleted panel (nothing to save it to).
- D3 adds one GET per 404 save; bounded, no retry loop.

## Planner Notes

- Self-approved: frontend-only fix; D3 option (b) as the recommendation, subject to the design skeptic.
- No migration (V163 not used).
