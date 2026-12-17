## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 2a037e2bb0029e99ee58ca65fcaa49ba7fb21f43. The change dir is uncommitted (ticket.md, proposal.md, design.md,
tasks.md, specs/dashboard-change-signals, specs/dashboard-tabs). I read the round-1 report as a set of claims and checked
each one against the code again.

### What I verified (with evidence)

- Spawn-cwd guard printed `READY ambient=/home/matt/Development/helio branch=bug/stale-output-settings-warm-copy/HEL-2172`.
- **Round-1 CR1 (D2 compares the metadata's own `updatedAt`): addressed in substance.**
  - The owner rule is now `settingsUpdatedAt > meta.updatedAt`, applied per Output.
  - Both sides come from one column. `updateOwned` writes `updated_at = Instant.now()` (OutputRepository.scala:242-245),
    then returns `findById`. So the PATCH response and a GET both carry the DB-stored value, and so does the new signal
    field. The comparison is exact, and equal values are not stale.
  - The panel-scope rule compares against `window.capturedAt`. That value is `serverNowMs()` taken when the request
    STARTS (panelPageThunk.ts:84,171, panelsPageCases.ts:46).
  - The serverNow offset is measured when the response arrives (refreshChangeSignals.ts:25-26). So `serverNowMs` runs
    behind true server time, and any error leans toward an extra refetch. That is the safe direction.
  - The Risks line about table sort, filter and pin was corrected.
- **Round-1 CR2 (the cache itself respects the signal): addressed (D3a/D3b, task 3.4).**
  - One wording gap remains, about `fetchedAt` (CR 2 below).
  - Context: HEL-2043 already clears the whole cache on an apply or Undo (outputMetaCache.ts:91, via
    `refreshHeldOutputs`, outputFreshness.ts:77).
- **Round-1 CR3 (hook the one write function): addressed for `PATCH /api/outputs/:id`.**
  - `updateOutput` has 4 callers: tableRendererPersistence.ts:19,34,48 and useOutputImmediateActions.ts:41.
  - The tasks no longer contradict each other: 3.5 is the write-through and 3.6 is the server-side paths.
  - **But the design's claim that "every Output settings write in the client" goes through that function or the four
    named server-side paths is false.** See CR 1.
- **Round-1 CR4 (freshness bound): addressed. D5 states it, and the Playwright spec forces the refresh with a reload or a
  visibility change.**
  - One overclaim remains in the spec wording (CR 3).
  - Against the ticket: every acceptance criterion is about loading by address. Change signals are fetched while the
    tabs hydrate (hydrateTabs.ts:146).
  - `applyWarmEntry` cannot apply a copy without a signal (`isContentValid` returns false for an absent signal,
    warmValidity.ts:29).
  - So the address-load cases are covered with no time bound. The ≤2-minute in-app bound for changes made elsewhere goes
    beyond the ticket and matches the existing content-signal contract (openspec/specs/dashboard-tabs/spec.md, the dot
    requirement). That is acceptable.
- **Round-1 CR5 (disclosure): addressed.**
  - D1 says the timestamp is new to a dashboard-only grantee and gives the reasoning.
  - Task 2.2 amends the class doc.
  - The delta adds a scenario for the grantee.
- D1 is implementable as stated.
  - The data query's outer alias `o` is the DISTINCT subquery, not `outputs` (DashboardChangesRepository.scala:41-48).
    So `o.updated_at` has to be selected inside the subquery as well. DISTINCT still gives one row per Output.
  - `schemas/dashboards/dashboard-change-output.schema.json` exists.
- Row windows depend on Output settings. The owner rows response carries `metric` and `columns` from the server
  (panelPageThunk.ts, the `metric: result.metric` path). So dropping a stale Output's windows is necessary, not optional.
  The design does this.
- Capture skips a window whose page-0 refetch is pending: pending sets `lastFetchOk: undefined` (panelsPageCases.ts:43),
  and capture requires it to be true (warmCapture.ts:67). So I could not build a concrete case where an owner copy holds
  fresh metadata next to a pre-save window. That reduces my round-2 concern about the owner window rule to a clarity issue
  (CR 4).
- The in-memory path: `restoreFromMemory` already turns a stale window into an `invalidateOutput` bump
  (showDashboardPanels.ts:60-69). D2 extends the same loop.

### Verdict: REFUTE

### Change Requests

1. **D4 / Context / task 1.4: the pipeline draft save is an Output-settings write that is not enumerated.**
   - What the code does:
     - `usePipelineDraftSave.ts:184` calls `saveDraft` → `POST /api/pipelines/:id/draft/save` (draftSaveService.ts:22-30).
     - Server-side, that runs `PipelineDraftWrites.updateOutputs` (PipelineDraftWrites.scala:228-233). It replaces
       `name` and `config` and bumps `updated_at`.
     - It never goes through `outputService.updateOutput`, so D4's write-through does not see it.
     - It is not one of the four server-side paths that D4/task 3.6 say dispatch `refreshChangeSignals`.
   - Why it matters: the new requirement says "A save made in this tab SHALL take effect for every dashboard showing that
     Output immediately". Today, a draft save in this tab followed by an in-app open of A is covered only by chance, if a
     run-finish invalidation lands first.
   - Required:
     - Correct the Context sentence "Every Output settings write in the client goes through ...".
     - Add the draft save to D4 and state its mechanism. For example: dispatch `refreshChangeSignals` on a successful
       save, or `invalidateOutput` plus signal refresh for the Outputs the response or the request edits.
     - Add it to task 1.4's list, to 1.6 (a jest case) and to 3.6. Add a 4.2 mutation for it.
     - Make 1.4's list open-ended in wording: "every path that writes `outputs.name`/`outputs.config`, found by grepping
       the backend writers (`updateOwned`, `PipelineDraftWrites.updateOutputs`, `PatchSetApplyForward`,
       `PatchSetApplyRollback`) and tracing each one to its client caller". It must not be a closed list that an
       executor ticks off.
2. **D3a / task 3.4: define `fetchedAt` as the server-time instant when the scoped read STARTED, not when it finished.**
   - The problem: `fetchOutputMeta` sets `entry.value` inside `.then` (outputMetaCache.ts:155-172). If `fetchedAt` is
     stamped there, a per-panel read that saw the pre-save row but resolved after the save gets `fetchedAt > S`. Then
     D3a never evicts it, and the grantee keeps old settings until the next unrelated invalidation.
   - Required:
     - State "request start, `serverNowMs()` read before the request is issued". This is the same convention as
       `window.capturedAt`.
     - Add a jest case to 1.6: a read in flight across a save, then signals report `settingsUpdatedAt` between start and
       completion, so the entry is evicted.
3. **Spec delta (dashboard-tabs, new requirement): correct the "on the page becoming visible again" guarantee.**
   - What the code does: the visibility refresh is rate-limited to one per 30 s (`SIGNALS_VISIBLE_MIN_GAP_MS`,
     tabsBrowserTriggers.ts:30,82), and it runs only on a dashboard view (tabsBrowserTriggers.ts:68).
   - The failing sequence:
     - The user returns to tab 1, which triggers a refresh.
     - Within 30 s they switch to tab 2 and save O.
     - They come back to tab 1, and no refresh fires.
     - An in-app open of A then shows old settings for up to 2 minutes. That contradicts the scenario "opening A from
       inside the app after the page becomes visible again shows them too".
   - Required, one of:
     - Reword the requirement and scenario to the real bound: on load or reload, on becoming visible (at most once per
       30 s), and otherwise within 2 minutes.
     - Or have D5 bypass the gap.
   - The Playwright case in 1.7 must make exactly one visibility change, more than 30 s after any trigger-driven refresh
     (a fresh page has `lastRefreshAt = 0`, so the first one fires). Say so in 1.7, so the test is not green only by
     timing.
4. **D2: state the in-memory test precisely and make the window rule uniform.**
   - The ambiguity: for `restoreFromMemory`, "drop stale Outputs' windows" has no metadata to compare against. The
     in-memory list entry holds no `outputMeta` (`setListEntry` takes only panels, contentCapturedAt and readScope). An
     implementer could compare against the held cache entry's `updatedAt`, or rely on D3a alone. These behave
     differently when the cache entry was evicted or cleared (for example by HEL-2043's `cache.clear()`).
   - Required: specify a window rule for both scopes and both paths, `signal.settingsUpdatedAt > window.capturedAt`,
     next to the owner metadata rule (`settingsUpdatedAt > meta.updatedAt`) used for seeding.
     - Both inputs are always present on a window.
     - The rule needs no cache lookup.
     - It is already the panel-scope rule.
     - It also covers any future capture path that could pair fresh metadata with a pre-save window.
   - Update task 3.2/3.3 and the 1.6 jest cases to match.

### Non-blocking notes

- HEL-2043's server-side edit paths (patch-set apply/Undo and the in-conversation proposal outcome) already go through one
  non-assistant seam: `refreshListsForEdits` (patchSets/state/refreshListsForEdits.ts; callers patchSetsSlice.ts:317 and
  assistant/state/proposalOutcomeListeners.ts:59). Dispatching `refreshChangeSignals` there covers both without
  touching HEL-1875's assistant files. The design should name it. Check separately whether `applyProposal`
  (dashboardsThunks/ProposalReviewPage) edits Outputs.
- Task 2.2 amends the class doc. The inline comment at DashboardChangesRepository.scala:57-60 ("the query reads only
  (dashboard id, bound output id, newest captured_at)") makes the same claim and must be amended too.
- Robustness: D4 could also raise the held signal's `settingsUpdatedAt` for O locally from the PATCH response's
  `updatedAt` (no request). Then an own save stays effective in this tab even after something clears `outputMetaCache`
  (HEL-2043's `cache.clear()`) before the next signal refresh.
- The design's [Clock] note says both values are "DB time". `updated_at` is actually JVM `Instant.now()` on the writing
  instance, stored by the DB. Both sides still read the same column, so the comparison is exact. Only the wording is
  wrong.
- The file-length budget holds: outputMetaCache.ts 202, warmRestore.ts 95, showDashboardPanels.ts 154,
  warmListeners.ts 223 lines.
