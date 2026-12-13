## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD dac1cf6760a16f95ead73d914a59fab989437c9c (worktree == main tip; planning artifacts uncommitted).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=... branch=feature/shared-pipelines-palette-recents/HEL-2094`.
- Owner ruling: still driver-relayed (ticket.md "Owner ruling"). I cannot read Linear comments, so it stays a claim.
  The design follows it exactly (both places, "Shared" marker, re-check per request, revoke drops pre-revoke recents).
- Round-2 CR1 (observer re-records a revoked pipeline after the prune): resolved. D4 now records a pipeline visit only
  when the route id is in `state.pipelines.items`, with that item's title. I read `RecentVisitsRouteObserver.tsx`: the
  effect depends on `[location.pathname, sources, pipelines]`, so a list replace re-runs it. With D4, a refresh that
  omits X prunes X, the effect re-runs on the new `items` without X, and writes nothing. Task 4.6 has the case
  ("on `/pipelines/X`, a refresh omitting X leaves X out of storage after the observer re-runs"). 4.11 now names
  `RecentVisitsRouteObserver.test.tsx:55` as a reversal. 5.1 reopens the palette both on the revoked pipeline's page
  and from `/`.
- D4's "a first visit is still recorded once the list loads" premise: the list does get loaded on `/pipelines/:id` on
  both shells. Desktop: `ResourceContextList.tsx:90-94` dispatches `fetchPipelines()` while the collection is `idle`.
  Phone: `usePickerCollectionLoad.ts:23` does the same at phone width. A palette open also loads it (D2), and the
  observer re-runs on that, so the visit self-heals.
- Round-2 notes: D6 now covers "searching while the read is pending" (indexing state), and 4.12 tests it.
  `isIndexing` today reads only `statuses` (`useResourceSearchActions.ts:190-192`), so D6 is a real change. It is
  specified and tested. 5.1 now says to confirm how the palette opens on a phone first.
- D2 reconcile completeness: the only reducers that write `state.pipelines.items` are `fetchPipelines.fulfilled`
  (l.157-158), `deletePipeline.fulfilled` (l.230-231), `createPipeline.fulfilled` (l.240-267) and
  `pipelineRootsReplaced` (l.125-133, in-place `roots` only). `updatePipeline.fulfilled` does not touch `items`, and
  `pipelinesScheduleReducers.ts` writes no `items`. D2 covers create and delete. See the notes for the other two.
- Live-tree premises (re-checked cold): `fetchPipelines` `condition` refuses once `succeeded`
  (`pipelinesThunks.ts:79-82`). `useResourceIndexing` dispatches only on idle/failed (l.82-84), so today a revoke
  mid-session is never seen. `isSharedPipeline` is fail-closed (`pipelineListAccess.ts:16-30`). The search, recent and
  prune readers all use `selectOwnedPipelines` today (`useResourceSearchActions.ts:138`,
  `useRecentPaletteActions.ts:75`, `recentVisitsListeners.ts:125`). `resolveTitle` prefers the persisted title
  (`useRecentPaletteActions.ts:43`), which is what D3 reverses for pipelines.
- Scope: both ACs trace to tasks (marker: 3.4/3.5/3.7, 4.4/4.5; per-open re-check and revoke drop: 3.1/3.3/3.6,
  4.1/4.5/4.6, 5.1). Driver requirements: viewer and editor (4.2/4.4/5.1), landing view `/pipelines/:id` (4.5/5.1),
  no owner-only action (4.7), red first with mutations (1.1/4.8), desktop and 390 px and both themes (5.1). The plan has
  no backend, schema or contract change. That is right, because the server already re-checks grants (HEL-2077).
  `pipelinesSlice.ts` is 353 lines, and 3.8 plus the Fix-in-PR rule cover a split.
- No placeholders, TODOs or deferred decisions block implementation.

### Verdict: CONFIRM

### Non-blocking notes

- A late `fetchPipelines.fulfilled` can bypass the freshness gate. D1 gates shared rows on `paletteReadFresh`, but the
  rows come from `items`. Take a `fetchPipelines` that was dispatched earlier, for example by the side list on page
  load. If it lands after the current refresh fulfilled, it replaces `items` with an older payload while
  `paletteReadFresh` stays true. If a revoke fell between the two GETs, the revoked pipeline would show as a shared row
  again, the observer could re-record it, and the prune on `fetchPipelines` success would keep it. The window is
  milliseconds wide, right after page load, so I am not blocking on it. One cheap fix: have `fetchPipelines.fulfilled`
  set `paletteReadFresh = false` when a refresh has already fulfilled. Another: store the refresh payload's shared ids
  and intersect `shared` with them. Either one also makes the spec line "an earlier read SHALL NOT be enough" hold
  literally.
- `pipelineRootsReplaced` updates `item.roots` in place. A refresh whose GET read the server before a draft save
  committed, and which lands after the adopt, overwrites that item's `roots` with the stale value until the next read.
  Today this was a once-per-session race. Now it can happen on every palette open. The impact looks low: the detail
  page reads `currentPipeline.roots`, and the list item's copy is secondary. Consider adding the id to a
  "changed during read" set like `createdDuringRead`, or noting it as accepted in D2.
- If the desktop list load fails (status `failed`) and the palette is never opened, a pipeline visit is no longer
  recorded at all (D4). Before, it was recorded with no title. This is acceptable and consistent with "never trust
  an unlisted id". A short mention in D4 would help.
- Owner ruling unverified (comments not readable from this role).
