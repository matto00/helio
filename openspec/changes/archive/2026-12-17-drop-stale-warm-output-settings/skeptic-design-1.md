## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (change dir uncommitted: ticket.md, proposal.md, design.md,
tasks.md, specs/dashboard-change-signals, specs/dashboard-tabs).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.
- The design's premises, checked against the live code:
  - `OWN_WRITE_SOURCES` has no Output-update entry. Only `deleteOutput`, `deleteSource` and `deletePipeline` call `dropWarmForOutputs`
    (`frontend/src/features/dashboards/tabs/warm/warmListeners.ts:198-213`). CONFIRMED.
  - `contentQuery` is `GREATEST(d.last_updated, MAX(p.last_updated))`, and `dataQuery` already joins `outputs o`
    (`DashboardChangesRepository.scala`). CONFIRMED.
  - `OutputRepository.updateOwned` bumps `updated_at` for a name or config write (lines 244-245), and so do `PipelineDraftWrites.scala:231`,
    patch-set apply (`PatchSetApplyForward.scala:105` → `outputService.update`) and rollback/undo (`PatchSetApplyRollback.scala:187`).
    Run-time schema writes (`updateSchemaInternal`, called from `RunSucceededWritesChain.scala:291` and `PipelineRunBackfill.scala:187`)
    do NOT bump it. So a pipeline run does not move `settingsUpdatedAt`, and the design does not turn every run into a cold load. Good.
  - Home maps `DashboardChange` to its own `HomeDashboardChange(dashboardId, contentUpdatedAt, dataUpdatedAt)` (`HomeSummaryService.scala:27`),
    so a new field on `DashboardOutputChange` does not reach Home. D1's reason for keeping `contentUpdatedAt` narrow holds.
  - `applyWarmEntry` returns false BEFORE seeding anything (`warmRestore.ts:52`), so on a fresh page load a rejected stored copy leaves
    nothing in `outputMetaCache`.
  - `outputService.updateOutput` calls `invalidateOutput(outputId)` (`outputService.ts:57`). That bumps the generation, so in THIS tab
    the held metadata becomes unservable (`isServable`), but the stale value stays in the map.
  - `peekOutputMeta` (used by `buildWarmEntry`) returns the held value REGARDLESS of generation (`outputMetaCache.ts:181-185`).
  - `seedOutputMeta` overwrites any held entry unconditionally and stamps it with the current generation (`outputMetaCache.ts:191-202`).
  - Table column sort, filter and pin persist through the SERVICE `updateOutput` directly, not a thunk
    (`frontend/src/features/panels/ui/renderers/tableRendererPersistence.ts:19,34,48`). The only thunk caller is `useOutputImmediateActions.ts:41`.
  - Change signals are refreshed on load, when a tab is added, when the page becomes visible (30 s minimum gap) and every 2 minutes
    (`tabsBrowserTriggers.ts:18,30,82,94`; existing spec `openspec/specs/dashboard-tabs/spec.md:153`). An in-app open reads whatever
    `state.dashboardTabs.changeSignals` holds (`showDashboardPanels.ts:50,139`).
  - `Output.updatedAt` is serialized as `output.updatedAt.toString` (`OutputProtocol.scala:196`), the same `Instant` rendering
    `settingsUpdatedAt` would use. Every `output`-scope warm copy stores it in `outputMeta[id].updatedAt`.
  - The per-panel `output-meta` route a dashboard-only grantee uses carries no `updatedAt` (`outputFromPublicMeta` sets `updatedAt: ""`,
    `outputMetaCache.ts:66-78`). The repository's security comment says "No other column is read".

### Point-by-point on the orchestrator's questions

(a) D1, a per-Output `settingsUpdatedAt`: the right axis. Widening `contentUpdatedAt` would change the tab changed-dot and Home semantics.
The disclosure is real but small. A grantee can't see an Output's edit time today (the per-panel route returns no timestamp). They could
infer it at polling granularity by re-reading the per-panel config. Acceptable, but the design must say plainly that the field is new
information, and must update the repository's security rationale (CR 5).

(b) D2, own writes not excusing the rule: correct. Comparing against `contentCapturedAt`: WRONG, see CR 1. The copy's metadata is not
captured at `contentCapturedAt`. It is whatever `outputMetaCache` held when `buildWarmEntry` ran (`peekOutputMeta`, generation-blind). This
cuts both ways:
- A hole: a copy captured AFTER the save can still carry pre-save metadata.
- Needless cold loads: every table sort, filter or pin on a dashboard cold-loads it on return.

(c) D3: on the address-load path, a rejected stored copy seeds nothing, so there is nothing to drop. On the in-memory path, a rejected list
falls through to a cold `fetchPanels` while the stale entry may still be served: `fetchOutputMeta` serves while
`isRetained` holds, including the 30 s remount grace after `releaseTab`. So D3 matters, but only on the in-memory path. As written, it is
also triggered only by a REJECTED copy, which leaves the cases in CR 2 uncovered.

(d) D4, a separate listener: correct. An `OWN_WRITE_SOURCES` entry would call `noteOwnDashboardWrite` and re-capture, which excuses the copy.
But a listener on thunks misses the table-persistence service calls (CR 3). For the in-app open in the same tab: the memory list is dropped
by `dropWarmForOutputs`, and the held metadata was already generation-bumped by the service. So the thunk path is covered for the in-app
open. Non-thunk writers are not.

(e) Acceptance-criterion coverage: task 1.7 lists every actor and route. But "another person / another tab / agent + in-app open" cannot be
made green deterministically under the current signal-refresh contract unless the design says how the signal gets refreshed (CR 4).
The design also has no test for the hole in CR 1 or CR 2.

### Verdict: REFUTE

### Change Requests

1. **D2: compare against the metadata's own `updatedAt`, not `contentCapturedAt`.** Repro of the hole on the proposed design:
   - Another tab or person saves O at S.
   - This tab still holds O's old metadata, retained by warm tab A (no local invalidation happened).
   - The user opens dashboard C (bound to O) cold: `fetchPanels`, so `contentCapturedAt` > S. The card serves the old O from the cache.
   - C is captured with that old `outputMeta`.
   - Every later restore of C passes `settingsUpdatedAt(S) <= contentCapturedAt` and seeds the old settings.

   Revise D2 as follows:
   - For an `output`-scope copy, the rule is per Output: `settingsUpdatedAt > parseInstant(entry.outputMeta[id].updatedAt)`, or the meta
     is missing, means not valid. This is exact, needs no own-write excuse, and also covers any copy written by a late debounced
     `scheduleWrite` (`boundedWarmStore.removeWhere` cancels only timers whose key is already stored).
   - For a `panel`-scope copy, no metadata is stored or seeded (`warmRestore.ts:64`). Rejecting its list does not fix anything. The stale
     source for a grantee is the in-memory scoped `outputMetaCache` entry (handled by CR 2).
   - Correct the Risks line "Any Output edit … rare". Table sort, filter and pin write Output config on every interaction
     (`tableRendererPersistence.ts`). Under the `contentCapturedAt` rule, each one cold-loads that dashboard on return. Either remove
     that cost with the rule above, or accept it explicitly with a reason.

2. **D3: make `outputMetaCache` itself honor `settingsUpdatedAt`, not only when a copy is rejected.** Two cases are open:
   - The stale value is served to a cold open of a dashboard that has no warm copy (the C scenario in CR 1).
   - An in-memory restore passes because no copy was rejected.

   Specify:
   - (i) When change signals arrive (`changeSignalsReceived`), drop or invalidate every held entry whose `value.updatedAt` is older than
     a reported `settingsUpdatedAt`. A scoped (grantee) entry has no `updatedAt`, so record the fetch instant on `Entry` and compare
     against that.
   - (ii) `seedOutputMeta` never replaces a held value whose `updatedAt` is newer than the seeded one.
   - Add a jest case for each, red on main.

3. **D4: hook the single write seam, not the thunks.** `PATCH /api/outputs/:id` has one client function, `outputService.updateOutput`.
   `tableRendererPersistence.ts` calls it directly with no thunk action, so a thunk listener never sees those writes.
   - Either drop the warm copies from that service (or a hook it calls next to `invalidateOutput`), or enumerate every caller in the
     design with how each one is covered.
   - Also state how Output edits that arrive through `applyPatchSet`, `undoPatchSet`, `applyProposal` and the HEL-2043 in-conversation
     apply are covered in this tab. Listening to their actions is allowed: only the HEL-1875 source files are off-limits.
   - Resolve the contradiction between task 1.4 ("thunk/service") and task 3.4 ("listener on the Output-settings thunks").

4. **Spec and tests: state the signal-freshness bound for changes made elsewhere.** The new scenario "A change made elsewhere invalidates
   the copy … loads or opens A → A shows the saved settings" has no freshness bound. An in-app open uses signals that may be up to 2 minutes
   old (`tabsBrowserTriggers.ts:18`), the same bound the existing content rule has (`dashboard-tabs/spec.md:153`). Either:
   - state that bound in the requirement and scenario ("once the change signals report it: on load, on becoming visible, or within
     2 minutes"), and have task 1.7 trigger the refresh deterministically (a page reload, or a visibility change) before the in-app open; or
   - design a targeted `refreshChangeSignals([id])` before an in-app warm restore, and say what it costs.

   As written, the Playwright "another user / agent + in-app open" case is either red forever or green only by timing.

5. **D1: update the disclosure contract it changes.**
   - `DashboardChangesRepository`'s class doc says "No other column is read" and lists exactly what the system-context query may return.
     Add a task to amend it to name `outputs.updated_at`, with the reason.
   - Add a grantee scenario to the `dashboard-change-signals` delta that asserts what a dashboard-only grantee receives for
     `settingsUpdatedAt` (present, under RLS-enforced context).
   - Say explicitly in D1 that a grantee could not see this timestamp before: the per-panel `output-meta` route returns none.

### Non-blocking notes

- D2's tolerance of a missing `settingsUpdatedAt` from an older server is sensible. Keep it in a jest case.
- The in-app root cause stays probe-pending (task 1.3). That is fine under the debugging law, but the probe should specifically test the
  mechanisms above: the generation-blind `peekOutputMeta` capture, the unconditional `seedOutputMeta` overwrite, and the
  retained-but-stale held entry served on a cold open.
- Fetching the `/api/outputs/:id` response's `updatedAt` precision: the PATCH response may carry JVM nanoseconds while GET carries
  database microseconds. `parseInstant` truncates both to milliseconds, so a `>=` comparison is safe. Note it in the design.
