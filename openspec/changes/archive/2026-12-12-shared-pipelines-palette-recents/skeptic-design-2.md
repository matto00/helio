## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD dac1cf6760a16f95ead73d914a59fab989437c9c (worktree == main tip; planning artifacts uncommitted).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=... branch=feature/shared-pipelines-palette-recents/HEL-2094`.
- Owner ruling: still driver-relayed (ticket.md "Owner ruling"). I cannot read Linear comments, so it stays a claim.
  The design follows it.
- Round-1 CR1 (create/delete during refresh): resolved. D2 now specifies `paletteReadId`, `paletteReadFresh`,
  `createdDuringRead`/`deletedDuringRead`, the reconcile rule, and that superseded or rejected results change nothing.
  D4 prunes against the reconciled `items`. 4.1 and 4.6 cover both directions. I checked `pipelinesSlice.ts`: the only
  reducers that add to or remove from `items` (apart from the list replace) are `createPipeline.fulfilled` (l.240-267)
  and `deletePipeline.fulfilled` (l.230-235). `updatePipeline.fulfilled` does not touch `items`. The rule is complete
  for today's reducers.
- Round-1 CR2 (reversed tests): resolved. Tasks 4.9-4.11 name `sharedPipelineReaders.test.tsx` (tests at l.80, 105,
  117, 134 confirmed, header l.1-2) and `CommandPalette.recent.test.tsx` "renders all three kinds on / with NO slice
  loaded" (it is at l.245, not 244; trivial). They are in the red run (1.1).
- Round-1 notes: group 5 now exists. D2 states pending sets `paletteReadId` and `paletteReadFresh = false`. 4.3
  counts refresh dispatches, not GETs.
- Live-tree premises re-checked:
  - `fetchPipelines` `condition` (`pipelinesThunks.ts:79-82`) and the idle/failed-only dispatch
    (`useResourceIndexing.ts:82-84`) mean the list is read once per session today.
  - Search (`useResourceSearchActions.ts:138`), recents (`useRecentPaletteActions.ts:75`), observer
    (`RecentVisitsRouteObserver.tsx:42`) and prune (`recentVisitsListeners.ts:125`) all read `selectOwnedPipelines`.
  - `isSharedPipeline` is fail-closed (`pipelineListAccess.ts:20-30`). The palette option's subtitle `<span>` is
    inside the `<button>` (`CommandPalette.tsx` ~l.360-364), so the accessible name includes "Shared".
  - `pipelinesSlice.ts` is 353 lines; the new reducers will push it toward 400. Task 3.8 and the Fix-in-PR rule cover
    the split.
- Read the observer and store together (`RecentVisitsRouteObserver.tsx:44-58`,
  `recentHistoryStore.ts:149-158`). This produced the change request below.

### Verdict: REFUTE

One defect. It contradicts the spec and the planned e2e, and it is cheap to fix in the design.

### Change Requests

1. **The route observer re-records the revoked pipeline right after the prune, so "gone from the stored recent
   visits" fails whenever the grantee is on that pipeline's page.**

   Evidence:
   - `RecentVisitsRouteObserver.tsx:52-57` calls `recordVisit("pipeline", id, title)` for ANY `/pipelines/:id`, also
     when `title` is `undefined` (the id is not in the list).
   - Its effect depends on `pipelines` (l.58). Under D4 that is `state.pipelines.items`, and a fulfilled refresh
     replaces it with a new array.
   - `recordVisit` (`recentHistoryStore.ts:149-158`) writes the entry back to the top of the list and saves it.

   What happens: a grantee is on `/pipelines/X`. The owner revokes. The grantee opens the palette on that page,
   which is the natural flow. `refreshPipelineList.fulfilled` lands without X. The prune listener deletes X. React
   then re-runs the observer effect because `items` changed, and the effect writes X back to localStorage with no
   title. D3 still hides the row, but the stored entry is back. That breaks the spec ("A pipeline the read does not
   list SHALL be removed from the stored recent visits"; scenario "...and it is gone from the stored recent visits").
   Task 5.1's localStorage assertion goes red when the e2e reopens the palette on the revoked pipeline's page. The
   design never says where the grantee is at that point, so the implementer is left to guess or to change the test.

   Required: in D4 (and task 3.6), say what the observer does when the route's pipeline id is not in
   `state.pipelines.items`. One option: record a pipeline visit only when the id is listed. The effect re-runs when
   the list loads, so a first visit still gets recorded within the same visit, and an unlisted or revoked id is
   never written. Whatever rule is chosen:
   - add a 4.6 case: the user is on `/pipelines/X`, a refresh omits X, and X stays out of storage after the
     observer re-runs;
   - add `RecentVisitsRouteObserver.test.tsx:55` ("records a visit on arrival at /pipelines/:id", no slice loaded)
     to the 4.11 reversals if the rule changes what it asserts;
   - make 5.1 state that the grantee reopens the palette while still on the revoked pipeline's page, or cover both
     that page and another route.

### Non-blocking notes

- While the open's refresh is pending, shared rows are hidden. `isIndexing` and the coverage message
  (`useResourceSearchActions.ts:190-196`) read only `state.pipelines.status`, and the refresh never changes it. A
  grantee who types a shared pipeline's name right after opening sees "no results", then the row appears. Consider
  treating an unfresh pending refresh as "still searching" for pipelines. This is UX only; the spec allows it.
- 5.1 asks for 390x844. Before writing that leg, confirm how the palette opens on a phone (keyboard shortcut only,
  or a visible trigger). The driver's requirement says "where the palette and recents exist".
- On the first open, if `fetchPipelines` rejects but the refresh succeeds, `items` fills while `status` stays
  `failed`. The Pipelines page then shows its error state over loaded items until the next open retries. This is
  rare and acceptable, but a 4.1 case would pin it.
- Owner ruling unverified (comments not readable from this role).
