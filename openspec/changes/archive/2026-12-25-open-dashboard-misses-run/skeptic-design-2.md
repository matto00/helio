## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). I read the code and ran one jest probe of the real
`usePanelData` from scratch. No source file was changed and no server was started.

### What I verified (with evidence)

**D0 holds. It only removes outcomes that are possible today.**
- `updateRun` (`RunSucceededWritesChain.scala:229`) and `materializedWrites` (line 69) are independent today, so "fold settles, then
  the terminal write" is already one of the possible orders.
- Node write fails, pipeline present: the terminal write is still attempted, the original failure surfaces, and `succeeded` is still
  published (`publishTerminalAfter`). Same as today.
- HEL-1518 (reap mid-fold): the guard trips, the terminal write then loses, the answer is 409 and nothing is published. Same as today.
- HEL-1541/1594: `gatedWrites` already waits for the fold and then for `updateRun`. Unchanged.
- HEL-1564: `PipelineRunDeletedRecovery` decides from `won` and pipeline existence. A won write followed by a delete still answers
  success. A delete during the fold now always answers 404, which is one of today's two outcomes.
- HEL-1739: the auto-run firer hands its claim back while a run is open (`PipelineAutoRunDebounceFirer.scala:66-71`). The run now stays
  open through the fold, so an auto-run cannot fire during it. This is slightly better than today.
- HEL-2265: the delete removes the rows, and the node guard stops later node writes. Unchanged.
- Reaping: `PipelineRunExecutor.scala:223-228` keeps the run tracked until the last write, so the heartbeat covers the longer open time.
- It gives the client what it needs: `succeeded` in the record means the node writes have settled. A node write that FAILED also ends
  in `succeeded`, as today.

**Ordering on the server and in the fan-out.** Record (t1) comes before event (t2). A subscription registered before t2 gets the event;
one registered later reads the record. With D1 and D5 no window is left there. The remaining hole is in the card (change request 1).

**Other checks.** `openspec validate --strict` passes. No loop: the card's own check needs a newly recorded succeeded run. One
`runs/latest` and one `run-events` per connect, as today.

### Stated selection criterion
"close G1-G5; keep every HEL-1094/1174/1207/1392 rule; no extra request in the normal case."

### Prior change requests
- skeptic-design-1.md #1: "**`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.**" —
  RESOLVED. The Context claim is corrected (G5). D0 orders the write after the fold; I checked it above. Probe 1.5 and the mutation
  "old write order" are planned. *Opening* order: rows that name R1 now hold R1's data. *Stream already open* order: a record that
  reads `succeeded` now has readable rows, so dropping the later event is correct.
- skeptic-design-1.md #2: "**Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most
  once".**" — both arguments:
  - Write order: RESOLVED. Stated as an accepted, bounded limit, which the request allowed.
  - Announced ids: RESOLVED for the case raised. D3 keeps the SET of announced ids, and task 4.2 tests "two runs announced live then
    reconciled". Change request 3 below is the reverse direction, a new finding.
- skeptic-design-1.md #3: "**A card that subscribes after its rows settled, and after the run was handled, is never checked.**" —
  RESOLVED. D4 also checks when the pipeline id becomes known. Spec scenario "A card whose Output metadata arrives last", test 4.2 and
  a mutation in 4.5 cover it.
- skeptic-design-1.md #4: "**D3 contradicts the spec on cards that are already current.**" — RESOLVED for the case raised (one card
  behind, one current): equal cards are skipped, and `terminalListeners` and `invalidatePipeline` are defined. The older reconcile
  path still has the problem; see change request 2.
- skeptic-design-1.md #5: "**"Absent" has two meanings.**" — RESOLVED. Explicit `null` means none, absent means unknown, in D2, D3, the
  spec and task 2.2. Task 2.3 updates the schema.

### Criterion drift
Round 1 recorded "close G1-G4; ...". It is now "close G1-G5; ...". `refinement`: G5 was added because round 1 asked for it. Every prior
argument is answered under it.

### Verdict: REFUTE

### Change Requests

1. **D4's refresh is dropped in the exact case it exists for (G3), so the card still stays out of date.** D4 runs in an effect when the
   held run settles, uses `refresh`, and rejects `queueRefresh`. `refresh()` does nothing while `inFlightRef` is true
   (`useRefreshQueue.ts`). `usePanelData` clears `inFlightRef` in `.unwrap().then().catch().finally()`, which is several microtasks
   after the store has the rows. React runs the card's effect before that. The check is then spent: the same run does not trigger it
   again.
   - Probe: the real `usePanelData`, with a child effect that refreshes once when the window settles, outside `act`. With `refresh`,
     `getOutputRows` was called once (2 expected). With `queueRefresh`, twice. Same result in two runs.
     Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2269/evidence/.concertino/scratch/HEL-2269/skeptic-design-2/order.txt`,
     with `order.test.tsx` beside it.
   - Required: make the card's own check use a refresh that survives this moment. `queueRefresh` does, and it cannot re-read current
     rows here because the comparison has already said the card is behind. Correct the "`queueRefresh` was rejected" sentence, which is
     right only for live events. Cover both D4 outcomes: "announced as in D3" also calls this card's listener at that moment.
   - The G3 test must assert the second rows request with the real `usePanelData`, not a mocked `refresh`, and must not hide the order
     behind `act`. Add the mutation "`refresh` in place of the queued one".

2. **A reconnect still re-reads and announces to current cards, and D1 makes that more common.** D3 skips equal cards only "when the
   announcement comes from this comparison". The existing path (`reconcile`, not the first observation, new `succeeded` id) is not
   covered. Order: the page knows R1, the user leaves the dashboard, R2 finishes, the user returns. The card reads R2's rows. Then
   `runs/latest` answers R2. No card is behind, so the comparison does not fire, and the existing path announces R2 to everyone. The
   card reads its rows again and speaks. Today `runs/latest` goes out first, so the rows are more often still in flight and that refresh
   is dropped. With the stream opened first, the answer comes later. The spec forbids this ("opening or reconnecting the dashboard
   SHALL NOT request that card's rows again or announce an update for it"), as does the criterion "no extra notification when the
   cards' data is already current". State that EVERY announcement made by `reconcile` skips cards whose held run equals the run (an
   unknown held run is still told). Add a test for the return visit with current rows.

3. **One run can be announced twice: by the comparison, then by its live event.** The comparison runs before the "already observed" and
   "not terminal" returns, so it can announce S while `runs/latest` names a newer run that is queued or running. That return leaves
   `lastObservedRunId` unchanged. S's live event is published only after the gated writes (alerts, binary references, schemas), so it
   can arrive afterwards. The live path compares only with `lastObservedRunId`, and D3 says "Live events notify as today", so S is
   announced again. The criterion says "none twice for one run". This is not the accepted overlap limit, because the write phases need
   not overlap. State that the live path also drops a run already in the announced set, and add this order to test 4.2 with a mutation.

### Non-blocking notes
- A client that learns of a run from `runs/latest` between t1 and t2 may read `last_run_*`, Output schemas or alert state before they
  are written, and the later live event is dropped. This exists today on a reconnect and is short. Mention it under Risks.
- D4 says "A poll that reads a run just before its event causes no second read", but "Live events notify as today" means the event does
  cause one. Reword it: the card's own check causes none.
- The spec scenario "Healthy run whose own terminal write lands before its node writes" now says that this order cannot occur. Rename or
  rewrite it so that the title matches its content.
- D0 says the old-order tests "would wait forever". The control in `LateFinisherRunSpec` polls for 15 seconds and then fails its
  `require`. The conclusion does not change.
- After about ten failed runs, retention can remove the last succeeded run, so `lastSucceededRunId` becomes `null`. The design treats
  that as "nothing to do", which is safe. One test line would pin it.
- `workflow-state.md` still says `TICKET_TYPE: feature` for this High bug (also noted in round 1).
