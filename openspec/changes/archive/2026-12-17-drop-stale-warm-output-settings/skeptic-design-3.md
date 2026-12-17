## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43. The change dir is uncommitted. Its artifacts are ticket.md,
proposal.md, design.md, tasks.md and the two spec deltas. I treated the round-2 report and the design's "addressed" notes as
claims, and checked each one against the code.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.
- **Round-2 CR1 (draft save): addressed in the artifacts.**
  - Context (design.md:14-20) now gives an open list and says Execution traces every writer.
  - D4 names the draft save and gives its mechanism. Task 1.4 is open-ended, and 1.6, 1.7, 3.6 and 4.2 each cover it.
  - The backend writers match the code:
    - `OutputRepository.scala:244-245` updates name or config together with `updated_at`.
    - `PipelineDraftWrites.scala:231` updates name, config and `updated_at`.
    - I found no other writer of `outputs.config` or `outputs.name` in `infrastructure/persistence`.
    - `OutputWriteOps.scala:85` writes `schema` only, with no `updated_at`. That is consistent with D1's claim that a run
      moves nothing.
  - The registry D4 relies on exists: `pipelineOfOutput`, `pipelineIdOfOutput` and `invalidatePipeline` (outputFreshness.ts).
  - One gap remains in where the hook runs. See CR 3.
- **Round-2 CR2 (`fetchedAt` at read start): addressed.** D3 (design.md:61-64) says the instant is taken when the read
  starts, before the request is sent, never when it finishes. Task 1.6 has the in-flight-across-a-save case.
- **Round-2 CR3 (the real visibility bound): addressed.**
  - The code matches the stated bound: `SIGNALS_VISIBLE_MIN_GAP_MS = 30_000` and the gate on the dashboard view
    (tabsBrowserTriggers.ts:30,68,82), plus the 2-minute interval (:18,92-94).
  - D5, the new requirement text and its scenario all state that bound. Task 1.7 forces exactly one visibility change through a
    controlled clock or a test hook, never a sleep.
  - Every path that delivers signals goes through `refreshChangeSignals`: hydrateTabs.ts:146,200, tabsBrowserTriggers.ts:70
    and dashboardTabsListeners.ts:170. So hooking D3a on its fulfilment sees hydration too.
- **Round-2 CR4 (two explicit D2 rules): addressed.**
  - The metadata rule applies to owner stored copies only (`applyWarmEntry`).
  - The window rule (`settingsUpdatedAt > window.capturedAt`) applies to both scopes and both paths.
  - Tasks 3.2, 3.3 and 1.6 match.
- **Round-2 notes: taken up.**
  - D4 names the `refreshListsForEdits` seam. It already calls `refreshHeldOutputs()`, so `cache.clear()` runs
    (refreshListsForEdits.ts:39-40).
  - Task 2.2 covers the inline comment.
  - D1 selects inside the DISTINCT subquery (DashboardChangesRepository.scala dataQuery).
  - The [Clock] wording was corrected.
- **The spec delta is clean.**
  - I diffed the MODIFIED requirement against `openspec/specs/dashboard-change-signals/spec.md`. The only changes are the new
    field, the words "data and settings times", and the two new scenarios. No existing scenario was dropped.
- **I looked for new holes by tracing the path a stored copy is restored through within a session.**
  - `setListEntry` is called only from capture (warmCapture.ts:122) and from `applyWarmEntry` (warmRestore.ts:52).
  - So after a page load, the first in-app activation of every other warm tab goes through the stored path
    (`showDashboardPanels.ts:125-143`), using the signals fetched at hydration.
  - `applyWarmEntry` restamps every kept window with `currentGeneration(outputId)` (warmRestore.ts:240). That erases any
    generation bump made before the restore, including the one `updateOutput` makes (outputService.ts:57).
  - A window's `metric` and `columns` come from the server and depend on the Output's settings (warmRestore.ts:235-237).
    `lastQuery` holds only outputId, sort, filter and crossFilterEq (panelRowsReuse.ts:29-38). So a change to a metric's
    aggregation does not make the window miss.
  - This gives CR 1.
- **I checked whether a generation bump makes a mounted card refetch.** `useOutputMeta` reads again only on a change of
  `outputId` or on `subscribeOutputRefresh` (useOutputMeta.ts:47-91, 96-120). The outputFreshness.ts:276-278 doc says "a
  run or an ordinary edit never makes a mounted panel fetch". This gives CR 2.
- **I checked the draft-save caller.** `usePipelineDraftSave.ts:184-188` returns before `settleSaved` when the hook has
  unmounted (`if (!mountedRef.current) return;`). This gives CR 3.

### Verdict: REFUTE

### Change Requests

1. **D4 and the new requirement: a save made in this tab must not let a stored copy restore that Output's old row windows on
   the first in-app open after a load.**
   - **The failing sequence:**
     1. Load the app on dashboard B. Dashboard A is a warm tab with a stored copy that holds metric Output O's window.
        Signals are fetched at hydration.
     2. In this tab, change O's aggregation through `updateOutput`. D4 writes the result through to the cache, and
        `invalidateOutput` bumps O's generation.
     3. Open A from inside the app. A has no in-memory list entry, so this takes the stored path into `applyWarmEntry`.
     4. The held signal still carries O's settings time from before the save, so D2's window rule keeps O's window.
     5. `applyWarmEntry` restamps the window with the current generation (warmRestore.ts:240), and `isReusable` reuses it.
     6. A shows the old metric value.
   - **Why this is a design defect, not an edge case:**
     - The metadata is protected (D3b refuses to seed older metadata), but the window is not.
     - D4 itself says "D2 drops O's stale windows once signals arrive". The signal for an `updateOutput` save arrives only
       at the next 2-minute or visibility refresh.
     - That contradicts the new requirement: "A save made in this tab SHALL take effect for every dashboard showing that
       Output immediately", and "Such an Output's metadata and row windows SHALL be read fresh".
     - The ticket's correction names metrics explicitly.
   - **Required:**
     - Give D4 a same-tab mechanism that reaches the stored path's window rule with no request. Either:
       - D4 raises the held signal's `settingsUpdatedAt` for O, on every dashboard whose signal lists O, to the PATCH
         response's `updatedAt` (the round-2 robustness note); or
       - the window rule also treats a window as stale when the held `outputMetaCache` entry's `updatedAt` is later than
         `window.capturedAt`.
     - Apply the same mechanism to the draft save, using its saved Outputs, so it does not depend only on the signal
       round trip.
     - Add a jest case to 1.6 for "load, then save in this tab, then first activation of A through `applyWarmEntry`". The
       Output is a metric and its window must be dropped.
     - Add the matching Playwright case to 1.7: reload on B, save a metric Output's aggregation, then open A in-app. Add a
       4.2 mutation for it.
2. **D3a: remove or correct "generation bumped so mounted cards refetch".**
   - A generation bump does not make a mounted card refetch.
     - `useOutputMeta` re-reads only when `outputId` changes or `subscribeOutputRefresh` fires.
     - `refreshHeldOutputs` is the only path that fires `subscribeOutputRefresh`, and it clears the whole cache.
   - As written, the clause invites one of two wrong implementations:
     - a test that asserts behaviour the code does not have; or
     - wiring signal arrival to `refreshHeldOutputs`. That refetches every mounted Output on every 2-minute refresh, and it
       breaks outputFreshness.ts:276-278 ("a run or an ordinary edit never makes a mounted panel fetch").
   - **Required:**
     - State that D3a only evicts the entry and bumps the generation. The next mount, or the next window reuse check,
       then reads fresh. A dashboard that is already on screen is not refetched, and that is out of scope for this
       ticket.
     - Or, if a refetch of a mounted card is wanted, specify a per-Output mechanism and its cost. Either way, keep 1.6
       consistent with the choice.
3. **D4 (draft save): the eviction and the signal refresh must run on a successful save even if the editor has unmounted.**
   - `post` returns before `settleSaved` when `mountedRef.current` is false (usePipelineDraftSave.ts:185-188).
   - A user who clicks Save and immediately opens dashboard A from the app will hit this.
   - If the D4 hook sits in `settleSaved` or after that guard, the save is not reflected "immediately". The in-memory path
     waits for the run-finish invalidation, and the stored path waits for the next signal refresh.
   - **Required:**
     - Specify that the D4 draft-save step runs right after `saveDraft` resolves. It is guarded only by the session epoch,
       not by the hook being mounted. It can live in the hook before that guard, or in a small wrapper around
       `saveDraft`.
     - Add a jest case to 1.6 for "save resolves after the hook has unmounted".

### Non-blocking notes

- usePipelineDraftSave.ts is 374 lines. CR 3 must not push it past ~400 lines, or it has to be split in this PR (task 3.7
  already says so).
- An Output whose creator lost edit standing is dropped from the data query (HEL-1863 predicate). D2 then reads the missing
  field as "not stale". That is acceptable, because such an Output renders no data anyway, but it is worth one sentence in
  D2.
- D3a evicts only when the signal is strictly newer. A per-panel read that starts within the clock-offset error of a save
  could be evicted again on the next signal refresh. That is bounded, and it fails safe (one extra read).
