## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43. The change dir is uncommitted. The artifacts are ticket.md,
proposal.md, design.md, tasks.md and the two spec deltas. I treated the "Skeptic design-3 REFUTE ... addressed" notes as
claims and checked each one against the live code.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.
- **Round-3 CR1 (same-tab window rule before the restamp): addressed in the text.**
  - D2's window rule reads `knownSettingsAt = max(signal settingsUpdatedAt, localSettingsAt)`.
  - In `applyWarmEntry` the freshness check and the restamp sit in the same loop, and the check comes first
    (warmRestore.ts:72-87). So a rule added at :74 does run before the restamp at :86.
  - **The registry has a gap on the draft-save path. See CR1.**
- **Round-3 CR2 (D3a acts on the next read only): addressed.**
  - D3 now says eviction takes effect on the next read and is not wired to `refreshHeldOutputs`.
  - That matches the code: `useOutputMeta` re-reads only on an id change or on `subscribeOutputRefresh`.
- **Round-3 CR3 (draft save at resolve, epoch-guarded): addressed in location.**
  - The step is placed in `draftSaveService.ts`, outside the hook's unmount guard (usePipelineDraftSave.ts:184-188).
  - There is no import cycle. `draftSaveService.ts` imports only `httpClient` and types. `outputFreshness.ts` depends only on
    the session registry. `outputMetaCache.ts` imports `outputService`, `chartPanelModule` and `publicDashboardService`, and
    none of those reaches `draftSaveService`.
  - **The data source the step uses is wrong. See CR1.**
- **Window `capturedAt` clock.**
  - `capturedAt` is stamped with `serverNowMs()` when the page request starts (panelPageThunk.ts:171,
    panelsPageCases.ts:46).
  - So a `localSettingsAt` taken with `serverNowMs()` after the save resolves is on the same clock and offset. It is always
    later than the capture time of any window whose request started before the save.
  - Correctness needs `localSettingsAt >= commit time`. The design calls the value "a conservative lower bound"
    (design.md D4). That is the wrong direction: it is an upper bound. See CR4.
- **Does the `refreshListsForEdits` edit payload name Output ids? Mostly, no.**
  - `EditLike` is `{target: {kind}, op}`, with no id (refreshListsForEdits.ts:21-24).
  - The HEL-2043 outcome listener passes `"all"` for a patch outcome (proposalOutcomeListeners.ts:59-64). For other
    outcomes it passes synthetic `{target: {kind}, op: "create"}` items, again with no id.
  - Only `undoPatchSet` passes real `patchSet.edits` (patchSetsSlice.ts:317), and those carry `target.id`.
  - So the agent apply, which is the case the ticket names, always takes D4's fallback: "uses the dashboards' bound Outputs".
    That fallback is undefined. See CR2.
- **Does `applyPatchSet` reach `refreshListsForEdits`? No, not directly.**
  - The `applyPatchSet` thunk calls only `invalidateAffectedState` (patchSetsSlice.ts:257-268).
  - `invalidateAffectedState` does nothing for `output` edits (it handles panel, dashboard and source effects only;
    patchSetsSlice.ts:169-227).
  - The seam sees an apply only through the outcome listener, and only when `fresh` holds (proposalOutcomeListeners.ts:52).
  - Context and D4 both state that `applyPatchSet` "reach[es] refreshListsForEdits.ts". That is not true of the thunk. See
    CR2.
- **The stored-path metadata rule ignores `localSettingsAt`.**
  - `applyWarmEntry` seeds each `entry.outputMeta` unconditionally (warmRestore.ts:63).
  - D3b blocks that seed only when the cache holds an equal or newer entry.
  - `refreshListsForEdits` already calls `refreshHeldOutputs()`, which clears the whole cache (refreshListsForEdits.ts:39-40).
    D4's draft-save and patch-set paths evict without writing anything back.
  - After those paths the cache is empty for O. D3b then has nothing to protect, and D2's metadata rule compares only the
    held signal, which still predates the save. See CR3.
- **The draft-save response carries the full Outputs.** `DraftSaveResponse.saved.definition.outputs: Output[]`
  (types/draftSave.ts:80-83), and each `Output` has `updatedAt` (types/output.ts:70).
- **A pipeline draft Undo is another same-tab Output-settings writer, and the design does not name it.**
  - `usePipelineDraftUndo.ts:55` calls the service `undoPatchSet` directly. It does not use the thunk or
    `refreshListsForEdits`.
  - It restores the journaled definition, which includes Output name and config.
  - Neither Context's "known" list nor D4 names it. See CR5.

### Verdict: REFUTE

### Change Requests

1. **D4 draft save: take the Outputs from the save response, not from the output→pipeline registry.**
   - **Why the registry fails:** `pipelineOfOutput` is filled only by an owner metadata read or a seed in this session
     (`registerOutputPipeline`, called at outputMetaCache.ts:160 and :194).
   - **The failing sequence:**
     1. Load the page on the pipeline editor or on dashboard B. Dashboard A is a warm tab with a stored copy that shows O.
        A has not been restored in this session, so O is not registered.
     2. Save a draft that changes O's chart note or metric.
     3. The D4 step finds no registered Output of the pipeline. It evicts nothing and records no `localSettingsAt` for O.
     4. Open A from inside the app. A takes the stored path. Both D2 rules see only the pre-save signal. The stored metadata
        and window are kept and restamped, and A shows the old settings.
   - This is the ticket's in-app case, and it breaks the requirement "A save made in this tab SHALL take effect ...
     immediately".
   - **Required:**
     - At resolve, iterate `response.saved.definition.outputs`.
     - For each Output, write it through to `outputMetaCache`, the same write-through as D4's `updateOutput` path.
     - Record `localSettingsAt(O) = O.updatedAt`. That is the exact database value, on the same clock as
       `settingsUpdatedAt`.
     - Extend the 1.6 jest case: a draft save made BEFORE A's stored copy is ever restored in this page load, then the first
       in-app activation of A through `applyWarmEntry`, drops O's window and does not seed the old metadata.
     - Add the matching case to 1.7: reload on B, draft-save O, then open A in-app.

2. **D4 server-side edits: define the "all" case, and correct which paths reach the seam.**
   - **Correct the claim.** Context and D4 must stop saying that `applyPatchSet` reaches `refreshListsForEdits`. The thunk
     does not. Either:
     - hook `applyPatchSet`'s success directly; it holds `patchSet.edits` with `target.id`; or
     - show by test that every `applyPatchSet` also produces the fresh outcome the listener handles.
   - **Define the "all" fallback.** When the edits are `"all"` or carry no `output` id, the fallback must be concrete and
     need no request. One option is a session-wide settings floor: `localSettingsAllAt = serverNowMs()` taken after
     resolve, which `knownSettingsAt` reads for every Output. "The dashboards' bound Outputs" names no set: a stored copy's
     panels are not in memory until restored.
   - When an edit does name an Output id (`undoPatchSet`, and `applyPatchSet` if hooked), record `localSettingsAt` for those
     ids.
   - Add a 1.6 case: a patch outcome passed as `"all"`, followed by the stored-path activation of A, drops O's window and
     does not seed the old metadata.

3. **D2 metadata rule: compare against `knownSettingsAt`, not the signal alone.**
   - **Why the signal alone fails:** the patch-set path and the draft-undo path evict, or `cache.clear()` O, and write no
     fresh entry. `applyWarmEntry` then re-seeds the stored copy's old metadata, and D3b has no held entry to protect.
   - This happens in two cases:
     - an in-app open before the dispatched `refreshChangeSignals` lands, for the patch path; and
     - an in-app open at any time before the next 2-minute or visibility refresh, for any evict-only path that does not
       dispatch.
   - **Required:**
     - The metadata rule must skip seeding O when `knownSettingsAt(O) > entry.outputMeta[O].updatedAt`, with
       `knownSettingsAt` as defined in D2, including any floor from CR2.
     - Update task 3.2 and the 1.6 metadata-rule case to cover a `localSettingsAt`-only staleness, with a pre-save signal.

4. **D4 wording: `serverNowMs()` at resolve is an UPPER bound on the commit time, not a lower bound.**
   - The window rule needs `localSettingsAt >= the save's commit time`, so that every window whose request started before
     the save compares older.
   - "A conservative lower bound" invites the opposite choice: sampling before the request is sent. That would keep a
     window fetched between the request start and the commit.
   - **Required:**
     - Reword: "taken after the response resolves, never before the request; this is an upper bound on the commit time, so
       any earlier-started capture compares older. The cost is at most one extra read."
     - Where the response carries the Output's `updatedAt` (the `updateOutput` and draft-save paths), use that exact value
       instead (CR1).

5. **Context and 1.4: name the pipeline draft Undo as a known Output-settings writer, and give it a D4 mechanism.**
   - `usePipelineDraftUndo.ts:55` calls the service-level `undoPatchSet(applicationId)`. It reaches neither the thunk nor
     `refreshListsForEdits`.
   - It is the Undo toast shown right after a draft save, and it rewrites the same Outputs' configs.
   - **Required:**
     - Add it to the known list.
     - Give it a mechanism. For example: after it resolves, read the pipeline's Outputs, which it already does through
       `getPipelineWithDefinition` (:58), and apply CR1's write-through plus `localSettingsAt`. Do this before the
       `mountedRef` guard at :60.
     - Add 1.6, 1.7 and 4.2 coverage.

### Non-blocking notes

- D4's `updateOutput` write-through must be a registered hook, or a wrapper outside `outputService.ts`.
  `outputMetaCache.ts:11` already imports `outputService`, so a direct import back from `outputService` creates a cycle.
  The design's "small hook the service calls" wording allows the right choice. State it, so the executor does not take the
  direct import.
- `refreshListsForEdits` already clears the whole `outputMetaCache` through `refreshHeldOutputs()` for any output, pipeline
  or source edit. D4's "evict the cache entry for every Output id" is therefore redundant there. Do not add a second,
  conflicting eviction.
- `localSettingsAt` should live in a dependency-free module, like `outputFreshness.ts` (or inside it), so that
  `draftSaveService`, `outputService`'s hook, `refreshListsForEdits` and `warmRestore` can all import it without a cycle.
  It should also declare its session-reset coverage, as `serverClock.ts:162-166` does.
