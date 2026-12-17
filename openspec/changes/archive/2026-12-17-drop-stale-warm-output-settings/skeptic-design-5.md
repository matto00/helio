## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43 (change dir uncommitted). I read ticket.md, proposal.md,
design.md, tasks.md, both spec deltas, skeptic-design-4.md, and the live code. Every "addressed" note in design.md was
treated as a claim and checked against the code.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.
- **Round-4 CR1 (draft save takes its Outputs from the response): addressed.**
  - D4.2 iterates `response.saved.definition.outputs`.
  - `DraftSaveResponse.saved.definition.outputs: Output[]` (types/draftSave.ts:80-83). `Output.updatedAt` exists.
  - The backend bumps `updated_at` for every surviving Output on a draft save (PipelineDraftWrites.scala:231). The
    response therefore carries the exact value the signal will report.
  - `draftSaveService.ts` imports only `httpClient` and types, so the registry import adds no cycle.
  - Tasks 1.6b and 1.7 cover a stored copy that was never restored and a resolve after the hook unmounts.
- **Round-4 CR2 (the "all" case is defined, and the seam claim is corrected): addressed.**
  - The floor `allAt` is concrete and needs no request.
  - Context now says that the thunks reach only `invalidateAffectedState` for Output edits. That is true of
    `applyPatchSet` (patchSetsSlice.ts:263-266).
  - `undoPatchSet` does call `refreshListsForEdits` (patchSetsSlice.ts:316-317). D4.3 hooks both at the service anyway
    (patchSetService.ts:24-38, where `invalidateAll` already lives), so the thunk difference does not matter.
- **Round-4 CR3 (the metadata rule uses `knownSettingsAt`): addressed.**
  - D2's metadata rule reads `knownSettingsAt(O) > entry.outputMeta[O].updatedAt`.
  - Today `applyWarmEntry` seeds unconditionally (warmRestore.ts:63), so the rule has a precise place to go.
- **Round-4 CR4 (wording: an upper bound, sampled after resolve): addressed.**
  - D4 now says "sampled AFTER the response resolved ... an upper bound on the commit time".
  - Where the response carries `updatedAt`, D4 uses that exact value.
- **Round-4 CR5 (pipeline draft Undo): addressed.**
  - `usePipelineDraftUndo.ts:55` calls the service-level `undoPatchSet`.
  - D4.3 records at that service, which runs before the hook's `mountedRef` guard at :61. The Undo is in Context,
    task 1.4 and task 1.7.
- **Backend writers of `outputs.name/config` are exactly two:**
  - `OutputRepository.updateOwned` (:244-245), reached from `OutputRoutes:114`, `PatchSetApplyForward:105` and
    `PatchSetApplyRollback:187`.
  - `PipelineDraftWrites.updateOutputs` (:231).
  - Both stamp `updated_at`. An agent apply (MCP, API, or the in-conversation patch apply) reaches
    `outputService.update`, so the signal for the agent AC moves. D6 still proves this by test.
- **D1 is feasible as written.**
  - `o.updated_at` is functionally dependent on `output_id`, so adding it to the DISTINCT subquery
    (DashboardChangesRepository.scala:42-48) changes no row count.
  - The class doc (:22, "No other column is read") and the inline comment (:57-60) are the two places task 2.2 amends.
  - The MODIFIED delta keeps all six existing scenarios and adds two.
- **Client service functions that write Output settings:** I ran a grep of `httpClient.patch|put|post` over
  `features/` (output, pipeline, proposal, patch-set and draft paths). It found:
  - `updateOutput` (outputService.ts:56);
  - `saveDraft` (draftSaveService.ts:26);
  - `applyPatchSet` and `undoPatchSet` (patchSetService.ts:25, 33);
  - `applyProposalOutcome` (assistant/services/proposalOutcomeService.ts:76-84, owned by HEL-1875);
  - the dashboard, pipeline and combined proposal applies.

  The last three create resources; they do not edit existing Outputs. D4 maps every Output-editing path: four at
  their services, and the assistant apply through `refreshListsForEdits` (it reaches there with `"all"`; see note 1).
- **The address-load AC never uses a stored copy without a fresh signal.**
  - `hydrateTabs` awaits `refreshChangeSignals` before `boundedRestore` (hydrateTabs.ts:146-147).
  - `isContentValid` refuses a copy when there is no signal (warmValidity.ts:28-29).
  - So a change from another tab, another person or an agent is always checked against a server time from this page
    load. Unrelated metadata comparisons (`settingsUpdatedAt` against `meta.updatedAt`) read the same DB column, so
    they are exact.
- **"Captured after the save but holding older metadata" is closed.**
  - `peekOutputMeta` ignores generation (outputMetaCache.ts:183-187). After `invalidateOutput` or `invalidateAll`,
    the old value is still in the map and can be captured into a new stored copy.
  - Today `updateOutput` only bumps generation (outputService.ts:57). This is a plausible in-app mechanism, and D4.1's
    write-through removes it.
  - D2's metadata rule compares the metadata's own `updatedAt`, not the capture time. So such a copy is refused on the
    next restore, whether the trigger is the registry in this session or the signal after a reload.
- **Both restore paths have a hook point for the window rule.**
  - `applyWarmEntry` checks before it restamps (warmRestore.ts:74 then :86).
  - `restoreFromMemory` checks at :60-69 (which calls `invalidateOutput`, so cached metadata also becomes unservable).
    The panel-scope `kept` set is built at :80-93.
  - The stored path then runs `restoreFromMemory` (showDashboardPanels.ts:143), so a window that was already in Redux
    is caught too.
- **The ACs trace to tasks.**
  - AC1, the steps (address load and reload): 1.7 and 4.3.
  - AC2, another tab, another person or an agent: 1.5 for the signal, 1.7.
  - AC3, an unchanged dashboard opens warm: 1.6b and 1.7.
  - AC4, red first: 1.5-1.8 and 4.2 (mutations).
- **No placeholders block implementation.** "Execution checks the response shape" (D4.3) has two defined branches, and
  both are safe: per-id, or the floor. The in-app root cause is left to the 1.3 probe. That is acceptable because D2-D4
  act on every place a card reads from: `outputMetaCache`, the stored `outputMeta`, and the row windows in both paths.

### Verdict: CONFIRM

All five round-4 revisions are present in the artifacts and match the live code. I found no hole that would make an
acceptance criterion fail or a required test impossible to write.

### Required revisions

None.

### Non-blocking notes (Execution can settle these by probe or with a one-line edit)

1. **The assistant apply's floor is set one request late.**
   - `refreshAfterApplied` awaits `fetchDashboardsRequest()` before it calls `refreshListsForEdits`
     (proposalOutcomeListeners.ts:35-59).
   - In that gap, a stored-path activation can seed old metadata. `applyProposalOutcome` has already called
     `invalidateAll`, but a seed stamps the current generation.
   - `refreshHeldOutputs()` then clears the cache and re-reads mounted panels, so the metadata heals itself.
   - Execution should confirm in 1.7 that a quick in-app open after an in-conversation apply ends up correct. If it does
     not, find an earlier non-assistant point to set the floor, and do not edit HEL-1875's files.
2. **The floor conflicts with two spec sentences.**
   - After any patch-set or proposal apply in this tab, the floor `allAt` makes every Output's stored metadata and
     every older window stale for the rest of the page session. Only the panel lists stay warm.
   - The new scenario "An unchanged dashboard still opens warm" ("without requesting ... any Output's metadata") and the
     requirement's last sentence are then false within that session. AC3 itself still holds: the copy is still used,
     and the test path uses an ordinary update.
   - Add a one-line carve-out to the delta (after an apply or Undo in this tab, metadata and rows are re-read for the
     rest of the page session). Otherwise a final-gate reader may read the floor as a spec violation.
   - The dashboard, pipeline and combined proposal applies only create resources. Execution can skip the floor there
     after confirming that by probe, which reduces how often this applies.
3. **The existing requirement lists every reason a warm tab may re-read, and the delta does not update it.**
   - "Recently used tabs stay warm for 15 minutes" (openspec/specs/dashboard-tabs/spec.md:98-100) lists the reasons:
     a run, a content change, or new data.
   - The new ADDED requirement adds a fourth reason without modifying that one, so the archived spec would contradict
     itself.
   - Prefer a MODIFIED delta of that requirement (and of "The warm copy survives a reload", :132-134) that names a
     settings save as a further reason.
4. **Guard the write-through against out-of-order responses.** Two quick table-click PATCHes can resolve in either
   order. Apply D3b's "never overwrite an equal or newer version" to the D4.1/D4.2 write-through, and take the `perOutput`
   max rather than the last write.
5. **Window capture times and `settingsUpdatedAt` come from different clocks.**
   - The window rule compares `settingsUpdatedAt` (the writing JVM's clock) with `window.capturedAt` (`serverNowMs`, an
     estimate within one round trip).
   - This is the same accepted precision as the existing `dataUpdatedAt` rule. The design's "[Clock] ... exact" claim
     should apply only to the metadata rule.
6. **A cross-tab in-app open is bounded by the 2-minute or visibility refresh, by design (D5).** The ticket's ACs require
   only the load path for changes made elsewhere, so this is correct as specified. Do not let the final gate treat the
   bound as a defect.
