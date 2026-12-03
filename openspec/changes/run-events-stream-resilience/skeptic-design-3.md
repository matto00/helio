## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `2283ab5028ca04e39bf1f2c5b8a7370a0d69c541` (main HEAD; the change dir is untracked).

### What I verified (with evidence)

- **D4 subscribe-then-reconcile closes the round-2 gap.** In `PipelineRunStreamRoutes.scala`, the
  route calls `registry.subscribe(...)` before `complete(HttpResponse(...Chunked...))`. In
  `PipelineRunRegistry.subscribe` (lines 99-123), `preMaterialize()` runs and then
  `subscribers.add(ref)` is called synchronously. So the subscriber is registered before any
  response header reaches the client, and "validated SSE response, then read the record" leaves no
  gap. The terminal publish happens after the durable writes: `PipelineRunTerminalWrites.publishTerminalAfter`
  (HEL-1366, lines 29-40) publishes only once `writes` completes. That means a terminal published
  before the subscription is already in `run-history/:runId`. The one residual hole is a terminal
  write that *fails* but still publishes, which leaves the record non-terminal while the event is
  missed. D5's redux-wins rule covers it for every page-initiated run. The orphan reaper covers it
  eventually.
- **The `run-history/:runId` route exists** (`PipelineRunHistoryRoutes.scala:19`, with
  `schemas/pipelines/pipeline-run-record.schema.json`). Round 2 already confirmed that its access
  rule matches run-events.
- **onTerminal dedup** is specified as at most once per watched run (spec: "at most once"), with a
  jest case and a "drop the dedup" mutation. Consistent.
- **D5 widened redux-wins, checked against every `sseActive` setter.** Running `grep setSseActive(`
  over `frontend/src`, the only `true` setters are `handleRunPipeline` and `handleDryRun`
  (`usePipelineRunAndSaveActions.ts:76,91`) and Save & run (`usePipelineDraftSave.ts:169`). Each
  resets redux `runStatus` to `queued` in the same synchronous segment: `submitPipelineRun.pending`
  in `pipelinesSlice.ts:277-279`, and `draftSaveRunPending` in `pipelinesSlice.ts:81-83`, which is
  dispatched on the line before. Save & run settles through `draftSaveRunSettled`: `succeeded` or
  `blocked` become terminal `succeeded`/`failed`, while `refused` and `failed` set `null` and clear
  `sseActive` themselves (`usePipelineDraftSettle.ts:97-106`, `usePipelineDraftSave.ts:178-180`).
  So a terminal redux status always belongs to the run this page started.
  - Runs not started from the page (scheduled, another tab, another user) never set `sseActive`, so
    the hook is inactive for them. That is the existing behaviour, and the change does not alter it.
  - Could redux-wins mask a *different* run that is genuinely running on an open stream? That would
    need the stream to stay open after this page's redux settled terminal. D5's new `sseActive`
    clear closes the stream in exactly that state, and a hook-terminal closes it through
    `onTerminal`. Safe.
  - The chip is the only status display. `SpineRunStatus` is the only `sseStatus ?? runStatus`
    renderer. `MobilePipelineHeader.tsx:91`'s `inSessionStatus` is only null-checked to toggle
    `SpineLastRunMeta`, so putting the precedence in `SpineRunStatus` covers both headers.
- **The new `sseActive` clear skips `onTerminal`. Is that harmful?** `onTerminal`
  (`usePipelineRunStream.ts:43-81`) does four things: `setSseActive(false)`, `resetRunScopedState`,
  re-preview every Output, and `refreshRunHistoryAfterRun`. For every path that can make redux
  terminal, the page already does the equivalent at settle time:
  - `handleRunPipeline` and `handleDryRun` call `refreshRunHistoryAfterRun()` and
    `refreshVisibleOutputPreviews`.
  - Save & run calls `refreshRunHistoryAfterRun` and `refreshVisibleOutputPreviews` with the saved
    Outputs.
  - The run-scoped preview reset already happened on `submitPipelineRun.pending` and
    `draftSaveRunPending` (`outputsSlice.ts:271-277`).

  Skipping `onTerminal` therefore loses nothing. It removes a redundant second reset and refetch,
  and it shortens the HEL-972 analyze deferral (`usePipelineEditorState.ts:99-115`), which helps.
  The design does not say any of this (see note 1).
- **D6 intermediate assertion: can only the stream produce it?** Before the POST is released:
  - redux is `queued`, because `submitPipelineRun.pending` has run and the POST is held at the
    browser, so the backend has no run;
  - the frontend sets no axios timeout (a grep for `timeout:` in `frontend/src` finds only
    `requestIdleCallback`), so the held POST cannot reject and clear `sseActive`;
  - `sseStatus` is `running`, from the fulfilled partial body;
  - the first assertion requires the reconnecting marker.

  The marker disappearing while `displayStatus` stays `running` requires `stale` to become `false`.
  Only the hook's validated-reconnect path sets that. The real backend stream delivers nothing,
  because no run exists yet. The placeholder `runId` reconcile gets a `404` (HEL-1939 contract), and
  D4 then keeps the stream open. D5's clear does not fire, because redux is non-terminal. So yes:
  only a successful reconnect can produce this observation. The final step's claim has been reworded
  to "proves only that the chip settles". Honest.
- **Prior CRs.**
  - Round 1, CR 1 (the hang premise and D3a) and CR 2 (a feasible Playwright mechanism) were
    confirmed addressed in round 2. They are unchanged.
  - Round 2, CR 1 is addressed substantively by both (a) and (b), not by re-wording. The D4 order
    was rewritten, and the spec now says "SHALL first open the stream and, once the response is
    validated, ... read that run's record". D5 and its spec scenario now read "stale or not". Race
    and dedup jest cases were added, with the "reconcile before subscribing" mutation.
  - Round 2, CR 2 is addressed: the intermediate assertion was added before the release, and the
    final-step claim was narrowed.
  - Round 2 non-blocking notes:
    - explicit `changeOrigin: true` and `/health` coverage: added to D3a and task 3.3;
    - the permanent-refusal scenario: moved under the hook requirement;
    - probe script location and lint scope: `frontend/scripts/` is inside root `eslint .`
      (`eslint.config.cjs` ignores do not exclude it) and inside Prettier's scope;
    - `listen(0)` ports: specified;
    - idle `sseActive` after a drop: addressed by the D5 clear.
- **File budget.** `usePipelineRunEvents.ts` is 214 lines and `usePipelineRunStream.ts` is 89.
  Reconnect, reconcile and dedup will push the hook toward 400, and task 6.2 covers splitting it.

### Verdict: CONFIRM

### Non-blocking notes

1. **D5's `sseActive` clear: state the trigger and its consequences explicitly.**
   - Make it edge-triggered on redux `runStatus` *becoming* terminal, and say that "non-terminal"
     includes `sseStatus === null`. That covers the dev dry run whose SSE terminal never arrives.
   - Record in design.md that the clear makes `onTerminal` not fire, and why that is safe: the page
     already refreshes previews and history at settle, and the run-scoped reset already ran on
     `pending`.
   - Add one jest case: a new run started after a D5-cleared run opens its stream, and the leftover
     level state does not immediately close it again.

   This applies to the *healthy* path too, not only the stale one. Whenever the synchronous POST
   resolves before the SSE terminal arrives, which `usePipelineRunAndSaveActions.ts:48-62` says is
   common, the stream now closes early.
2. **Reset `stale` (and arguably `status`) when the hook activates.** After a D5 clear while stale,
   the hook keeps `stale: true` and `status: running`. The next run's chip then reads
   `Running… (reconnecting)` while that run is merely `queued`, until its stream validates. It is a
   brief flash, and it amplifies the existing leftover-`sseStatus` glitch.
3. **Make the D6 race jest case genuinely order-sensitive.** The fake must model the server: the
   terminal event is delivered only to streams opened before the publish point, and the record
   reads `running` before that point and terminal after it. Otherwise a reconcile-first
   implementation passes too. The planned "reconcile before subscribing" mutation will expose a fake
   that is not order-sensitive. Build the fake that way from the start.
4. Specify what the hook does when the reconnected stream carries a *different* `runId`, for
   example a scheduled run on the same pipeline. Today any terminal ends the watch. "Adopt the
   newest observed `runId` as the watched run" would be a one-line rule.
5. `tasks.md` has an empty `## Standing Constraints` heading. Fill it or drop it.
