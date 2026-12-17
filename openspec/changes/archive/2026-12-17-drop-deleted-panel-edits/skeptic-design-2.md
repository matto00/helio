## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (branch bug/drop-deleted-panel-edits/hel-2171). The change dir
is untracked planning artifacts only. There is no code diff yet. I did not start servers; a design gate does not need them.

### What I verified (with evidence)

- **D1 is sound (AC1, AC3).** `panelsLifecycleCases.ts:85-97`: `deletePanel.fulfilled` clears the item, its
  `interactionState` and an originated cross-filter, but not `pendingPanelUpdates`. There is no `deletePanel.rejected`
  case. `deletePanel` (`panelThunks.ts:163-186`) returns `panelId` on the epoch early-return, so `fulfilled` fires and
  the server has deleted the panel. It dispatches only `markDashboardPanelsStale` and never `fetchPanels` itself.
- **D2 guard (round-1 CR2) is correct.** `markDashboardPanelsStale` (`:31-40`) nulls `loadedDashboardId` and does not
  clear `items`. `fetchPanels.pending` (`:41-60`) does not clear `items` either. `refreshLoadedDashboardPanels`
  (`patchSetsSlice.ts:234-249`) dispatches stale and then `fetchPanels`, and the conversation apply calls it
  (`proposalOutcomeListeners.ts:53-56`). So `panelsMatchDashboard(state.items, action.meta.arg)`
  (`panelsSlice.ts:220-222`) still sees the pre-fetch items at `fulfilled`. AC2 is covered on both change-set paths.
- **Pagination (round-1 CR1).** The design addresses it: the route takes `offset`/`limit`, the default is 200 and the
  cap is `Page.MaxLimit` (`PublicDashboardRoutes.scala:238-247`), and `PagedResult` has `total`
  (`types/models.ts:28-33`). The rule "prune only on a complete read" is right. The way the design gets `total` to
  the thunk is not workable as written (CR3).
- **D3 in design.md (round-1 CR3).** The bounds are now in design.md: the dashboard the batch was sent for; ids that
  were in the failed batch; ids in current `items` that belong to that dashboard; a complete read; and a failed read
  drops nothing. Backend check: `PanelService.batchUpdate` (`PanelService.scala:234-264`) returns `NotFound` for the
  first unresolvable id before its same-dashboard check (`BadRequest`) and before the ACL check. A 404 therefore really
  means "some sent id does not resolve". A 404 for an inaccessible dashboard makes the recovery read fail, so nothing
  is dropped. Both match D3. I accept D3 (b) over (a) with these bounds, for the reasons given in round 1.
- **Rejection value stays the toast string.** `panelContentThunks.ts:116-130` rejects with
  `"Failed to save panel changes."`. `toastListeners.ts:171` renders it. D3 keeps the payload a string and carries the
  status separately. That is feasible (`rejectWithValue(value, meta)` with a `rejectedMeta` thunk type). See the
  non-blocking note on `.unwrap()`.
- **StrictMode.** See the non-blocking note. I found no StrictMode hazard that breaks D1–D3.
- **The spec delta does not match D3 (CR1).** `specs/panel-write-accumulator/spec.md` still says "reads the
  **loaded** dashboard's panel list". It says this in the Requirement text ("a fresh read of that dashboard's panel
  list", where "that" points back to "the loaded dashboard") and in the scenario "A panel deleted by another client".
  That scenario also drops "the staged updates of panels it no longer returns" with no bounds. design.md D3 says
  explicitly "NOT whatever dashboard is loaded". Round-1 CR3 named this scenario. The spec is what the evaluator tests
  against, so the contradiction carries straight into the gates.
- **tasks.md 1.3 still states the refuted premise (CR2).** It reads "Confirm `fetchPanels` returns a dashboard's full
  panel list (no pagination)". Round-1 CR4 asked for this line to record the finding instead. The line is unchanged.
- **D2's `total` threading conflicts with D4 and with the parallel lanes (CR3).** D2 says "The service passes `total`
  through". The service is `fetchPanels(dashboardId): Promise<Panel[]>` (`panelService.ts:34-39`).
  - Production callers besides the thunk: `home/hooks/useShelfContent.ts:107` and
    `patchSets/ui/PatchSetReviewPage.tsx:268`.
  - 96 frontend test files import the service and reference `fetchPanels`. They mock it as an array-returning
    `jest.fn()`, often through a factory such as `jest.mock(".../panelService", () => ({ fetchPanels: jest.fn() }))`.
  - That includes 8 files in `features/dashboards/tabs/warm/` (for example `warmNonOwner.test.ts:14`,
    `warmRestore.test.ts:25`, `warmSharedDashboard.test.ts:37`), which is HEL-2172's area, and
    `assistant/state/proposalOutcomeListeners*.test.ts`, which is HEL-1875's area.
  - Changing the return type to `PagedResult` breaks every one of those mocks: `.items` or `.total` of an array.
  - Adding a new export for the thunk is not a way around this. Factory mocks do not define the new export, so the
    thunk gets `undefined` and `fetchPanels` rejects.
  - Either way the executor must edit test files that D4 forbids touching (`tabs/warm/`, assistant surfaces), and the
    plan has no task or budget for it. A competent implementer could read "passes total through" in at least three
    ways, with very different blast radius. The design has to decide.

### Verdict: REFUTE

### Change Requests

1. **spec.md: make the 404-recovery wording match D3.**
   - In the Requirement text, replace "a fresh read of that dashboard's panel list" (which points back to "the loaded
     dashboard") with the dashboard the failed batch was sent for.
   - Rewrite the scenario "A panel deleted by another client" so the THEN reads roughly: "the client reads, once, the
     complete panel list of the dashboard the batch was sent for, and drops only staged updates that were in the
     failed batch, are in the loaded items of that dashboard, and are absent from the fresh list. Every other staged
     update is kept."
   - Add the failed-recovery-read case ("if that read fails, nothing is dropped") as a scenario, or fold it into an
     existing one. It is in D3 and task 2.5 but not in the spec.
2. **tasks.md 1.3: replace "Confirm `fetchPanels` returns a dashboard's full panel list (no pagination)"** with the
   recorded finding: paged, default 200, cap 500, ordered by `lastUpdated desc`, pruning only on a complete read. Keep
   the `panelsRestored` note. The line as written asks the executor to confirm something false.
3. **design.md D2 (and D4, tasks 2.2): choose a completeness mechanism that keeps the
   `fetchPanels(dashboardId): Promise<Panel[]>` service contract its 96 mocking test files rely on, or explicitly plan
   and bound the ripple.** Two acceptable shapes:
   - (a) **Explicit limit (preferred: no signature change).** The service always sends an explicit
     `limit=PANEL_LIST_LIMIT` (500, equal to `Page.MaxLimit`; export the constant), and a read counts as complete when
     `panels.length < PANEL_LIST_LIMIT`.
     - No caller or mock changes type.
     - State in the design that existing mocked tests then count as complete reads, and why that is safe: pruning only
       drops a pending id that was in the pre-fetch items and is absent from the refetch.
     - Check whether any test asserts the exact GET URL, for example
       `dashboards/services/dashboardScopedServices.missingId.test.ts`, and list it as an expected edit.
   - (b) **New signature.** If you choose this, list every production caller and test file that must change, show that
     none is in `tabs/warm/` or the assistant surfaces, or carve D4 out explicitly and flag the overlap with HEL-2172
     and HEL-1875. Add the work as a task.
   - Either way, keep the jest case "an incomplete read prunes nothing" (task 3.1a), phrased for the chosen mechanism.
     It must apply to the D3 recovery read too.

### Non-blocking notes

- **The flush hook calls `.unwrap()`** (`usePanelUpdatesFlush.ts:94-102`). `unwrap` throws `action.payload` (the
  string) and loses `meta`. If the 404 status travels in `rejectedMeta`, D3 must read it from the returned action
  (`updatePanelsBatch.rejected.match(result)`), not from the unwrap catch. The D3 jest test should drive the real
  hook or thunk so that this cannot be missed.
- **StrictMode.** The unmount-flush effect (`:141`) runs its cleanup on StrictMode's simulated unmount. If
  `pendingPanelUpdates` is not empty when a grid mounts, a second flush fires at mount. That can happen after a failed
  unmount flush on a dashboard switch. That flush can 404 and start a second recovery read. It is bounded and the
  reducer is idempotent, so it is harmless, but the "Prove in the running app (StrictMode on)" step (3.5) should expect
  at most one extra read per 404, not exactly one.
- **Known gap worth one sentence in design.md.** Another client deletes a panel on X, and the user switches to Y before
  the tick. The unmount flush 404s. If Y's `fetchPanels.fulfilled` lands before the recovery read, `items` belong to Y,
  so D3 drops nothing. X's dead id then stays pending, and every Y batch 404s until reload. Y's recovery cannot drop
  it, because it was never in Y's items. This is the same harm as today, on a narrow race outside the ticket's ACs.
  Recording it is enough. Separately, a non-dead X id in Y's batch gets a 400 ("all panels in a batch must belong to
  the same dashboard", `PanelService.scala:250-251`). That is existing HEL-1575 behaviour and out of scope.
- **D5 wording.** "proven at jest level via a dispatched `fetchPanels` without A" reads like a bare action. Task 3.1a
  is correct (the real stale→thunk sequence). Align D5 with it.
