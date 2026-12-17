## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (branch bug/drop-deleted-panel-edits/hel-2171). The change dir
holds planning artifacts only; there is no code diff yet.

### What I verified (with evidence)

- **Premise (D1) holds.** In `frontend/src/features/panels/state/panelsLifecycleCases.ts:85-97`, `deletePanel.fulfilled`
  removes the item, `interactionState` and an originated cross-filter, but does not touch `pendingPanelUpdates`.
  `deletePanel.rejected` has no case. `usePanelUpdatesFlush.ts:94-106` sends every pending entry. On rejection it keeps
  everything (`.catch(() => {})`). D1 is correct, minimal and covers AC1 and AC3. The epoch early-return
  (`panelThunks.ts:179`) still resolves `fulfilled`, as the design says.
- **D2 premise: "panel lists are not paginated per dashboard" is FALSE.**
  - `panelService.ts:34-39`: `fetchPanels` GETs `/api/dashboards/:id/panels` with no params, types the response as
    `PagedResult<Panel>` and returns only `.items`, which discards `total`.
  - `PublicDashboardRoutes.scala:238-247`: the list route defaults to `Page.Default.limit`, capped at `Page.MaxLimit`.
  - `pagination.scala:11-12`: `Default = Page(0, 200)` and `MaxLimit = 500`.
  - `PanelRepository.scala:103-104`: the query is `sortBy(_.lastUpdated.desc).drop(offset).take(limit)`.
  - I found no per-dashboard panel cap in `services/panels`.
  - So the list is a 200-row window ordered by last update. On a dashboard with more than 200 panels, saving any panel
    moves it to the top, and the window shifts. A panel that is still on the server but fell out of the window is
    "in the pre-fetch items, absent from the payload", and D2 as written would drop its staged edit without a message.
  - The design's own risk line says that if the list is paginated, "D2 must not prune". Taken literally, that removes
    the only mechanism for AC2. This decision blocks implementation, and the design defers it to the executor.
- **D2 guard: one of the two offered mechanisms is broken on exactly the AC2 path.**
  - `refreshLoadedDashboardPanels` (`patchSetsSlice.ts:234-249`) dispatches `markDashboardPanelsStale` before
    `fetchPanels`. `deletePanel`'s own refetch does the same (`panelThunks.ts:182`).
  - `markDashboardPanelsStale` sets `loadedDashboardId = null` (`panelsLifecycleCases.ts:31-34`), so on both change-set
    paths the "pre-fetch dashboard id recorded at `pending`" is `null`.
  - Under that mechanism D2 would never prune on the paths it exists for. A jest test that dispatches a bare
    `fetchPanels.fulfilled` without the preceding stale/pending sequence would still pass. The other mechanism (the
    pre-fetch `items[0].dashboardId === action.meta.arg`, the same predicate as `panelsMatchDashboard`) is sound:
    `markDashboardPanelsStale` and `fetchPanels.pending` do not clear `items`.
  - Neither `fetchPanels.fulfilled` nor the thunk has a stale-response guard. The `items[0].dashboardId` predicate makes
    a late response for another dashboard a no-prune, which is correct.
- **Dashboard switch: staged edits outlive the switch.** `PanelList.tsx:311-312` keys `<PanelGrid>` by
  `selectedDashboardId`, so a switch remounts the grid. The hook's switch effect (`usePanelUpdatesFlush.ts:144-155`,
  with `resetPanelSaveState`) never runs, as the HEL-1575 comment at `:131-135` admits. Only the unmount flush
  (`:136-140`) clears dashboard X's entries, and only if it succeeds. If it fails, X's entries stay in
  `pendingPanelUpdates` while Y is loaded, and Y's grid sends them. That failure includes the very 404 this ticket is
  about.
- **Effect on D3 as written.** D3 reads "the loaded dashboard's panel list" and drops "pending ids absent from that
  list". It has no rule limiting which ids may be dropped. In the switch case above, every X entry is absent from Y's
  list, so D3 would drop the user's real edits on other panels without a message. That is the harm this ticket exists
  to remove. D3 also inherits the 200-row window problem, and it does not say what happens when the recovery read
  itself fails, for example when another client deleted the whole dashboard.
- **D3 rejection shape.** `updatePanelsBatch` (`panelContentThunks.ts:116-130`) catches everything and returns the
  string `"Failed to save panel changes."`. A comment there says that string is the toast text. Threading a status
  through is needed. The design names this and defers the mechanism to the executor, which is acceptable as long as the
  toast payload stays a string.
- **StrictMode.** The only effect involved is the unmount-flush effect. Under StrictMode's simulated unmount it runs
  with an empty `pendingPanelUpdates`, so it does nothing. The `fetchPanels` `condition` deduplicates a double
  dispatch. I found no StrictMode-specific hazard in D1, D2 or D3.
- **Warm restore.** `panelsRestored` (`panelsSlice.ts:94-104`) is a separate reducer. Excluding it from pruning is
  correct and is planned.
- **AC coverage.** Tasks cover AC1 (D1, 3.2, 3.3), AC2 (D2, 3.1), AC3 (D1 rejected, 3.1) and AC4 (1.4, 3.4). Scope is
  frontend only. No API or schema delta is needed for options (a) or (b), so the absence of a contract delta is correct.
- **Judging D3 (b) against (a).** I accept (b) in principle. Under (a) the ticket's own harm stays live: a reload loses
  the other panels' edits without a message. (b) costs one GET per failed 404 and needs no contract change. It is
  acceptable only with the guards in CR3. Without them, (b) is worse than (a), because it turns a visible failure into
  silent loss. If the planner would rather not carry those guards, (a) with the gap written down in design.md is an
  acceptable narrower choice.
- Not checked: whether the backend batch update is atomic. This is planned as task 1.2. It does not change the design
  choice.

### Verdict: REFUTE

### Change Requests

1. **design.md D2 and Risks: replace the false "not paginated" premise with a concrete completeness guard.** The list is
   paginated: a default 200-row window ordered by `lastUpdated desc` (evidence above). Specify that pruning happens only
   when the read is known to be complete. For example, `panelService.fetchPanels` exposes the `PagedResult` `total`,
   and pruning happens only when `offset === 0 && items.length === total`. The alternative is to request
   `limit=Page.MaxLimit` and still check `total`. Delete the sentence "if they are, D2 must not prune", which would
   leave AC2 with no mechanism. Add a jest case: an incomplete page (`total > items.length`) never prunes.
2. **design.md D2: decide the guard; do not leave it to the executor.** Mandate the pre-fetch
   `items[0].dashboardId === action.meta.arg` check (reuse `panelsMatchDashboard`). State that a pre-fetch
   `loadedDashboardId` is unusable, because `markDashboardPanelsStale` nulls it before `pending` on both change-set
   paths. Require the AC2 jest test to drive the real sequence: `refreshLoadedDashboardPanels` (stale, then
   `fetchPanels` through the thunk with a mocked service) or the equivalent stale → pending → fulfilled actions. A bare
   `fulfilled` dispatch is not enough.
3. **design.md D3 and the spec scenario "A panel deleted by another client": bound what recovery may drop.** Specify:
   - (a) The recovery reads the list of the dashboard the failed batch was flushed for: the hook's `dashboardId`
     captured at flush time, not "the loaded dashboard". The unmount flush can fail after a switch.
   - (b) Only ids that were in the failed batch are candidates, and only if they are also in the current `items` for
     that same dashboard. This is D2's "never drop an id the client never saw in the loaded list" rule, applied
     explicitly to D3.
   - (c) The same completeness guard as CR1.
   - (d) If the recovery read fails, nothing is dropped.
   - Add jest cases for (a), (b) and (d), including a staged edit from a previous dashboard that survives a 404 on the
     next one.
4. **tasks.md: add task lines for CR1–CR3.** Add the `total` threading (2.2 or a new 2.x) and the jest cases listed
   above (3.1). Update 1.3 so it records the finding (paginated, default 200, ordered by `lastUpdated desc`) rather than
   re-asking the question.

### Non-blocking notes

- Out-of-order same-dashboard responses. `markDashboardPanelsStale` makes the `condition` deduplication pass, so two
  `fetchPanels` calls for one dashboard can overlap. An older response could then prune an edit staged on a panel that
  was created after that older read began. This needs a reorder plus an edit on a brand-new panel, so it is narrow. A
  `requestId` check on `fulfilled` would close it, and so would recording it as a known gap.
- With (b), the deleted-elsewhere panel stays on screen until the next refetch, because the D3 read does not update
  `items`. That is acceptable for a narrow fix. Say so in design.md.
- Keep `updatePanelsBatch`'s reject payload a string (toast contract, `panelContentThunks.ts:124-128`). Carry the status
  in `meta` or a separate field.
