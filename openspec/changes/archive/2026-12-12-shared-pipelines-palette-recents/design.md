## Context

See proposal.md (Why). Client-only change; the server's `GET /api/pipelines?include=shared` already re-checks grants on
every request (HEL-2077, `pipeline-grantee-list` "Grant changes take effect on the next list request").

Current readers (`frontend/src`):
- Search: `features/commandPalette/useResourceSearchActions.ts` builds pipeline items from `selectOwnedPipelines`.
- Recent rows: `useRecentPaletteActions.ts` resolves titles from the PERSISTED `entry.title` first (HEL-519
  skeptic-final-1 CR1), falling back to `selectOwnedPipelines`.
- Recording: `RecentVisitsRouteObserver.tsx` records `/pipelines/:id` visits, titles from `selectOwnedPipelines`.
- Pruning: `state/recentVisitsListeners.ts` prunes pipeline entries against `selectOwnedPipelines` when
  `state.pipelines.status` transitions to `succeeded`. Today this would prune every shared visit at once.
- Indexing on open: `useResourceIndexing.ts` dispatches `fetchPipelines()` only when the status is `idle`/`failed`;
  `fetchPipelines`'s `condition` (`pipelinesThunks.ts:79`) refuses once `succeeded`, so the list is read once per
  session and a revoke during the session is never observed.
- Marker conventions: the palette marks a shared dashboard with `subtitle: "Shared"` (HEL-1773); the phone picker marks
  a shared pipeline the same way (`usePickerSelection.ts:147`). `isSharedPipeline` (`pipelineListAccess.ts`) is the one
  fail-closed role rule.

## Goals / Non-Goals

**Goals:** shared pipelines in palette search and Recent with the "Shared" subtitle; a fresh list read per palette
open; shared rows shown only from that read; stored entries pruned against it.

**Non-Goals:** backend/schema changes; Outputs of shared pipelines in search; changing owned-pipeline rows beyond what
D3 requires; any new palette command.

## Decisions

**D1. One selector for "pipelines the palette may show".** Add `selectPalettePipelines` (in
`features/commandPalette/state/`) returning `{ owned, shared }` view items from `state.pipelines.items` with
`isSharedPipeline`, where `shared` is EMPTY unless the current palette open's refresh has fulfilled (D2). Search,
Recent and the route observer use it (the observer uses the full list, see D4). Alternative: use
`state.pipelines.items` directly in each hook; rejected because the "fresh for this open" gate would be repeated three
times and one site would drift.

**D2. A refresh read per palette open that never disturbs other readers.** New thunk `refreshPipelineList` (in
`pipelinesThunks.ts`) calls `getPipelines()` with no `condition`. Its reducers do NOT touch `status`, `error` or
`errorKind` (the Pipelines page and side list must not flash a loading state or an error because the palette opened);
`pending` sets `paletteReadId` to its `requestId`, sets `paletteReadFresh = false`, and clears two id sets,
`createdDuringRead` and `deletedDuringRead`. While a refresh is pending, `createPipeline.fulfilled` (and any other
reducer that adds a pipeline to `items`) adds the id to `createdDuringRead`, and `deletePipeline.fulfilled` adds the id
to `deletedDuringRead`. On `fulfilled` for the CURRENT `paletteReadId` only, `items` becomes the payload, reconciled:
every item in `items` whose id is in `createdDuringRead` and absent from the payload is kept, and every payload item
whose id is in `deletedDuringRead` is dropped; then `paletteReadFresh = true`. A fulfilled or rejected refresh whose
`requestId` is not the current `paletteReadId` (superseded) changes nothing. A rejected current refresh leaves
`paletteReadFresh` false: fail closed, owned rows still show from the loaded list. This closes the race HEL-1119 alone
does not (refresh reads before a create commits, then replaces after it), in both directions. `fetchPipelines.fulfilled` clears `paletteReadFresh` ONLY when that
`fetchPipelines` started before the current palette read (a late, older list read must not revive a shared row;
skeptic-design-3 note 1). Start order is a counter: `fetchPipelines.pending` and `refreshPipelineList.pending` each bump
`listReadSeq` and record it (`fetchReadSeq`, `paletteReadSeq`), and the clear happens when `fetchReadSeq <
paletteReadSeq`. An unconditional clear would defeat a cold first open, where `fetchPipelines` is dispatched after the
refresh and normally lands after it. A `paletteReadPending` flag (true from the current refresh's `pending` until it
lands or fails) backs the D6 indexing state. `pipelineRootsReplaced` landing during
a read may have its list-item `roots` overwritten by the stale payload until the next read: accepted, the detail page
reads `currentPipeline.roots`. On every open edge
`useResourceIndexing` dispatches the refresh; when the list status is `idle`/`failed` it still also dispatches
`fetchPipelines()` as today, so other readers load (that first open therefore sends two GETs; accepted, it happens
once per session, and the tests count refresh dispatches, not raw GETs). Alternative: force `fetchPipelines` (status flips to
`loading`); rejected, it blanks the Pipelines page table and side list each time the palette opens. Alternative: no
refetch, trust the session's first read; rejected, a revoke during the session would never drop the row (AC).

**D3. Recent pipeline rows render only from the live list.** For `kind === "pipeline"` the persisted title is no
longer used: a pipeline recent row renders only if its id is in `owned` or `shared` from D1, with the live name. This
changes owned rows too (on `/` before the list loads they now appear once the open's read lands, not instantly) —
accepted because the client cannot tell an owned entry from a shared one without the live list, and trusting the
stored entry is exactly what the AC forbids. Dashboard and source rows keep the persisted-title behaviour unchanged.
Alternative: store an `accessRole` on the entry at record time and trust "owner" entries; rejected, it trusts stored
data and an entry recorded before the list loaded has no role.

**D4. Record and prune against the full live list.** The route observer records a pipeline visit ONLY when the
route's id is in `state.pipelines.items` (owned or shared), with that item's title; an unlisted id (list not loaded
yet, or revoked) is never written. The effect already re-runs when the list changes, so a first visit is still
recorded within the same visit once the list loads; a revoked pipeline whose page is still open is not written back
after the prune removes it (skeptic-design-2 CR1). Dashboard and source recording are unchanged. If the list never loads
(a failed read and no palette open), the visit is not recorded at all; accepted, an unlisted id is never trusted. The prune listener prunes pipeline entries against `state.pipelines.items`
on BOTH `fetchPipelines` reaching `succeeded` and a current `refreshPipelineList.fulfilled`, reading the RECONCILED
`items` after the reducer ran (never the raw payload), so a revoked pipeline's stored entry is deleted, not just hidden,
and a pipeline created during the read is never pruned. Pruning stays keyed on a successful read only (HEL-519 D4: a failed read never deletes).

**D5. Marker and navigation.** Shared rows get `subtitle: "Shared"` exactly as shared dashboards do in the palette; the
row's accessible name must include "Shared" (verify how `CommandPalette.tsx` composes the option's name; if the
subtitle is not in it, add it the same way for dashboards and pipelines). Selection uses the existing
`navigateToResource({kind: "pipeline", id})` → `/pipelines/:id`, the side list's `to`. The palette has no per-pipeline
command today (verify `BuiltInCommandActions.tsx`/`CreateCommandActions.tsx`); a test pins that none is offered to a
grantee.

**D6. Searching while the open's read is pending.** Palette search treats pipelines as still indexing (the existing
`isIndexing` state) while the current refresh is pending and not fresh, so a grantee typing a shared name right after
opening sees the indexing state rather than a confident "no results".

## Risks / Trade-offs

- [One extra `GET /api/pipelines?include=shared` per palette open] → one request per explicit user action, the same
  bound HEL-503 D2 accepted for retries; no polling.
- [Owned pipeline recents appear a moment later on a cold `/`] → D3 trade-off, stated in the spec.
- [Refresh racing `createPipeline`/`deletePipeline` reducers] → D2's created/deleted-during-read reconcile; jest tests
  for both orders and both directions.
- [Existing tests pin the reversed behaviour] → `sharedPipelineReaders.test.tsx` (palette readers owned-only) and
  `CommandPalette.recent.test.tsx` "renders all three kinds on / with NO slice loaded" (pipeline row from the persisted
  title) are deliberate reversals; tasks 4.9-4.11 replace their assertions as decisions, not fixture edits.
- [A file grown past ~400 lines] → split in this PR (Fix-in-PR).

## Planner Notes

- Owner ruling 2026-12-12 (driver-relayed, ticket.md) decides inclusion; self-approved: D1-D5.
- Outputs of shared pipelines are not in `GET /api/outputs`; out of scope, not raised as a follow-up unless found
  wrong in review.
