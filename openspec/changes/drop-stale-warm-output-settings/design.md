## Context

HEL-1575 keeps a warm copy of recently viewed dashboards: an in-memory list entry (`warmCache.ts`) and a stored
browser entry (`warmStore.ts`) holding the panel list, row windows, and, for an owner copy, Output metadata
(`WarmEntry.outputMeta`, taken by `buildWarmEntry` through `peekOutputMeta`, which ignores generation).
`applyWarmEntry` (`warmRestore.ts`) seeds that metadata with `seedOutputMeta`, which overwrites unconditionally
(`outputMetaCache.ts:193-202`); `restoreFromMemory` (`showDashboardPanels.ts`) restores the list with no request and
the cards read `outputMetaCache`.

Validity today (`warmValidity.ts`): the list is valid while `contentUpdatedAt <= max(contentCapturedAt,
ownWriteAt)`; a row window is fresh while its Output's `dataUpdatedAt <= capturedAt`. Server `contentUpdatedAt`
(`DashboardChangesRepository.contentQuery`) is `GREATEST(dashboards.last_updated, MAX(panels.last_updated))`. An
Output settings save writes `outputs.updated_at` (`OutputRepository:244-245`) and nothing else, so no signal moves.
`OWN_WRITE_SOURCES` has no Output update entry; only deletes drop copies (`dropWarmForOutputs`). Known client
Output-settings write paths (a starting list, NOT closed — Execution traces every backend writer of
`outputs.name/config/updated_at` to its client caller): `outputService.updateOutput` (thunks AND
`tableRendererPersistence.ts`, which calls it directly on every table sort/filter/pin); the pipeline draft save
(`draftSaveService.ts` -> `POST /api/pipelines/:id/draft/save` -> `PipelineDraftWrites.updateOutputs`, which
rewrites name/config and bumps `updated_at`); the pipeline draft Undo (`usePipelineDraftUndo.ts:55` ->
`patchSetService.undoPatchSet`, bypassing `refreshListsForEdits`); the `applyPatchSet`/`undoPatchSet` thunks (which
for Output edits call only `invalidateAffectedState`, `patchSetsSlice.ts:257-268`); proposal applies; and HEL-2043's
in-conversation outcome, which reaches `refreshListsForEdits.ts` with `"all"` and no Output ids. Signals refresh on
load, tab added, every 2 min while visible, and on `visibilitychange`->visible only on a dashboard view and at most
once per 30 s (`tabsBrowserTriggers.ts:30,68,82`).

The in-app mechanism is NOT yet probe-confirmed; Execution reproduces it on main and records the root cause first.

## Goals / Non-Goals

Goals: every acceptance criterion; an unchanged dashboard still opens warm; table sort/filter/pin clicks must not
turn every return into a cold load. Non-goals: see proposal.

## Decisions

**D1. Per-Output `settingsUpdatedAt` on the change signal.** The system-context data query already joins
`outputs`; select its `updated_at` INSIDE the DISTINCT subquery (the outer `o` alias is that subquery, not the
table) and carry it as `DashboardOutputChange.settingsUpdatedAt: Instant` (column is
NOT NULL). `contentUpdatedAt` stays narrow (Home maps to its own `HomeDashboardChange`; unaffected). Run-time schema
writes do not touch `outputs.updated_at`, so pipeline runs move nothing. **Access contract change:** this is a
timestamp NEW to a dashboard-only grantee (the per-panel `output-meta` route returns none). It is limited to Outputs
bound to panels of dashboards the caller's RLS context returned, reveals when settings were saved, not what they
are, and the grantee's own panels already render those settings. The `DashboardChangesRepository` class doc's "No
other column is read" rationale and the inline comment at lines 57-60 are amended to name `updated_at` and this reasoning; the spec gains a grantee scenario.
Contract: `dashboard-change-output.schema.json` gains required `settingsUpdatedAt`; protocol + `tabTypes` follow.

**D2. Per-Output staleness, compared with the metadata's OWN `updatedAt`, not `contentCapturedAt`.** An Output is
settings-stale for a held/stored copy when `signal.outputs[o].settingsUpdatedAt > meta.updatedAt` (owner metadata
carries the server `updatedAt`, `pipelines/types/output.ts:70`). This closes the hole where a copy captured after a
save still holds pre-save metadata kept alive by another warm tab. Own writes need no special rule. Granularity is
per Output, not per copy, and there are exactly two rules:
- **Metadata rule (what to seed; owner stored copies only, `applyWarmEntry`):** do not seed O's metadata when
  `knownSettingsAt(O) > entry.outputMeta[O].updatedAt` (`knownSettingsAt` defined below; it includes same-tab saves,
  because an evict-only write path leaves no cache entry for D3b to protect).
- **Window rule (both scopes, both paths, `applyWarmEntry` and `restoreFromMemory`):** drop a row window of O when
  `knownSettingsAt(O) > window.capturedAt` (its `columns`/`metric` can depend on settings, and the reuse key in
  `panelRowsReuse.ts:29-38` does not include them), where `knownSettingsAt(O) = max(signal settingsUpdatedAt(O),
  localSettingsAt(O))` and `localSettingsAt` is the D4 same-tab registry. This needs no request and runs BEFORE
  `applyWarmEntry` restamps a kept window with the current generation (`warmRestore.ts` step 4), so a same-tab save
  is never undone by the restamp even while the held signals still predate it.
The rest of the copy (panel list, other Outputs) restores warm, so a table sort on O costs one metadata read of O on
return, not a cold dashboard. The in-memory path holds no metadata to compare; its metadata correctness comes from
D3 and D4 acting on `outputMetaCache` directly. A signal entry lacking the field (old server mid-deploy), and an
Output absent from the signal because its creator lost edit standing (HEL-1863 predicate), read as "no signal
time" (only `localSettingsAt` can then make it stale); `isContentValid` still gates the copy. Accepted: such an
Output renders no live data for the caller anyway.

**D3. `outputMetaCache` itself respects `settingsUpdatedAt`.** (a) When change signals land
(`refreshChangeSignals` fulfilled), every held entry whose Output appears in a signal with `settingsUpdatedAt`
newer than the entry's version is evicted from the cache. Eviction takes effect on the NEXT read (the next mount or
`fetchOutputMeta` call): it does not make a mounted card refetch (`useOutputMeta.ts:47-120` re-reads only on an id
change or `subscribeOutputRefresh`), and signal arrival is NOT wired to `refreshHeldOutputs`, which would refetch
every mounted Output on every 2-minute refresh against `outputFreshness.ts:276-278`. Mounted cards are only on the
active dashboard, which is live and refreshed by its own existing paths. An owner
entry's version is `value.updatedAt`; a scoped (per-panel stub) entry has none, so the cache records `fetchedAt`
(server time via `serverNowMs`) taken when the per-panel read STARTS (before the request is sent), never when it
finishes: a read that saw the old row but finished after a save must still compare older than that save and be
evicted. A jest case covers a read in flight across a save. (b) `seedOutputMeta` never overwrites a held entry whose
version is equal or newer than the seeded metadata. This is what makes the in-memory path and the address-load path
both correct even when the copy-level rule (D2) does not run.

**D4. Same-tab writes: one registry, hooked at the HTTP service functions.**
*Registry.* A new dependency-free module (e.g. `panels/state/localOutputSettings.ts`, registered with
`declareSessionResetCoverage` and cleared on session reset) holds `perOutput: Map<outputId, ms>` and a session-wide
floor `allAt: ms | null`. `localSettingsAt(O) = max(perOutput[O], allAt)`; `knownSettingsAt(O) = max(signal
settingsUpdatedAt(O), localSettingsAt(O))`, read by BOTH D2 rules with no request.
*Where it is written.* Always inside the service function that makes the HTTP call, on success, BEFORE returning
to any caller, so no thunk/hook unmount or `mountedRef` guard can skip it. Times: the response's own `updatedAt`
wherever the response carries it (exact); otherwise `serverNowMs()` sampled AFTER the response resolved (never before
the request), which is an upper bound on the commit time and so never misses a pre-save window (window
`capturedAt` is `serverNowMs()` at request start, `panelPageThunk.ts:171`; over-dropping a window captured during
the request costs one re-read).
1. `outputService.updateOutput` (thunks and `tableRendererPersistence.ts`): `perOutput[O] = response.updatedAt` and
   write the returned Output through to `outputMetaCache`. The write-through is a hook `outputMetaCache` registers
   with `outputService` at module load (a direct import would cycle: `outputMetaCache.ts:11` imports `outputService`).
2. `draftSaveService.ts` (pipeline draft save): for each Output in `response.saved.definition.outputs`
   (`types/draftSave.ts:80-83`, each with `updatedAt`), `perOutput[O] = O.updatedAt` and write it through. It does
   NOT use the output->pipeline registry (`pipelineOfOutput` is filled only by this session's reads, so it misses an
   unrestored stored copy's Outputs).
3. `patchSetService.applyPatchSet` / `undoPatchSet` (every caller: the `applyPatchSet`/`undoPatchSet` thunks, which
   do not reach `refreshListsForEdits` for Output edits per `patchSetsSlice.ts:257-268`, AND
   `usePipelineDraftUndo.ts:55`, which calls the service directly and bypasses the seam): when the response names
   each edited Output with an `updatedAt`, set `perOutput`; otherwise set the floor `allAt = serverNowMs()` sampled
   after resolve. Execution checks the response shape and records which branch applies.
4. Proposal applies (`dashboards/services/proposalService.ts`, `pipelines/services/pipelineProposalService.ts`) and
   the HEL-2043 outcome, which reaches `refreshListsForEdits.ts` with `"all"` (`proposalOutcomeListeners.ts:59-64`):
   set the floor `allAt = serverNowMs()` after resolve at those service functions and in `refreshListsForEdits`
   (non-assistant file; HEL-1875's assistant files untouched). `refreshListsForEdits` already clears the whole
   `outputMetaCache`, so no per-id eviction is added there.
The floor drops every warm window and stored metadata captured before it on the next restore (the panel lists
still restore warm); it is used only for rare proposal/patch-set applies, never for table clicks.
Execution traces every backend writer of `outputs.name/config` (only `OutputRepository.scala:244-245` and
`PipelineDraftWrites.scala:231` per round 3) to EVERY client service function that can trigger it, lists each in
tasks.md with its branch above, and tests each, including a resolve after the calling hook unmounted. No
`OWN_WRITE_SOURCES` entry (it would excuse the copy). Signal refresh after these writes is not needed for the same
tab (the registry covers it); signals keep their D5 triggers.

**D5. Freshness bound for changes made elsewhere.** An in-app open uses the change signals the tab already holds.
Their real refresh triggers are unchanged: page load, tab added, every 2 minutes while visible, and becoming visible
on a dashboard view when the previous visible-refresh was at least 30 s earlier. The spec states exactly that bound.
A change made in another tab/by another person/by an agent is therefore guaranteed on the next page load or
reload (the ticket's acceptance path, unbounded by time: a stored copy is never used without a signal), and in-app
within that bound. Playwright forces the refresh with a real reload, or with exactly one visibility change made
more than 30 s after the last automatic refresh (driven by a controlled clock or a test-only hook, never by a
sleep). A targeted refresh before every warm restore was rejected: it adds a request
to every warm open, defeating the warm path.

**D6. Writers bump `updated_at`.** Execution verifies with a backend test that the ordinary update and the HEL-2043
apply path both advance `outputs.updated_at`; a writer that does not is fixed here.

## Risks / Trade-offs

- [Frequent writes] Table sort/filter/pin save config on every click; D2's per-Output granularity keeps the
  dashboard warm and costs one metadata read of that Output on return.
- [Clock] `settingsUpdatedAt` and `updatedAt` read the same `outputs.updated_at` value (written from the writing
  server's JVM clock, stored by the DB), so their comparison is exact; `fetchedAt` for scoped entries is server time from
  `serverNowMs` (same offset machinery as `contentCapturedAt`). Equal times are not stale.
- [Schema drift] Required new field: schema-drift and protocol tests must pass together.

## Migration Plan

No migration (no Flyway file). Additive response field; the client tolerates its absence (D2).

## Open Questions

None blocking. If the in-app probe shows a mechanism D2-D4 do not cover, Execution records it and extends D3.

## Planner Notes

- Self-approved: additive API field, no dependency, no migration. Out of scope: `panelsLifecycleCases.ts`,
  `usePanelUpdatesFlush.ts` (HEL-2171), assistant surfaces (HEL-1875); escalate if the fix needs them.
- Any file grown past ~400 lines is split in this PR (`outputMetaCache.ts` 202, `warmRestore.ts` 95).
- Proof: backend spec, jest, and a Playwright spec with real reloads and in-app opens, each red on main first.
- Skeptic design-1 REFUTE revisions 1-5 addressed by D2, D3, D4, D5, D1 respectively.
- Skeptic design-2 REFUTE: 1 draft save (Context, D4), 2 `fetchedAt` at read start (D3), 3 real visibility bound
  (D5, spec), 4 two explicit rules (D2); notes: `refreshListsForEdits` seam, inline comment, subquery, clock wording.
- Skeptic design-3 REFUTE: 1 `localSettingsAt` registry read by the window rule before restamp (D2, D4); 2 eviction
  acts on next read only, no `refreshHeldOutputs` wiring (D3); 3 draft-save step in `draftSaveService.ts` at resolve,
  epoch-guarded (D4); notes: lost-standing Outputs (D2), hook length avoided (D4).
- Skeptic design-4 REFUTE: 1 draft save uses `response.saved.definition.outputs` (D4.2); 2 Output ids absent ->
  floor `allAt`, `applyPatchSet` hooked at the service (D4.3-4); 3 metadata rule uses `knownSettingsAt` (D2); 4
  `serverNowMs()` sampled after resolve, an upper bound (D4); 5 draft Undo named, covered at the service (D4.3).
  Principle now: every same-tab write is recorded inside the HTTP service function, never in a thunk or hook.
- Skeptic design-5 CONFIRM. Its non-blocking notes bind Execution: (1) probe the HEL-2043 outcome floor gap in
  1.7, no HEL-1875 edits; (2) skip the floor for create-only proposal applies once a probe confirms they only
  create (spec carries the floor exception); (4) D4 write-through never overwrites a newer entry and the registry
  keeps the larger time per Output; (5) "exact" holds for the metadata rule only, the window rule is accurate to
  about one round trip like the existing new-data rule; (6) the D5 in-app delay is by design.
