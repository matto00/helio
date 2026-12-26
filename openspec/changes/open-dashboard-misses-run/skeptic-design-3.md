## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). Everything below comes from reading code. I ran no
jest probe and started no server. `openspec validate --strict` passes.

### What I verified (with evidence)

- **G1-G5 match the code**: `pipelineRunFanout.ts` (`connect`, `reconcile`), `useRefreshQueue.ts` (`refresh`),
  `PipelineRunRegistry.scala` (`subscribe`, `broadcastLocal`), `RunSucceededWritesChain.scala` (`updateRun` and
  `materializedWrites` are both eager).
- **D0**: `gatedWrites` already waits for the fold and then for `updateRun`, and `deletedRecovery` awaits every sibling. Moving the
  start of `updateRun` behind the fold gives an order that is possible today.
- **D2/D3 fields**: only `fulfilled` for page 0 can set the value, `pending` sets `lastFetchOk` to undefined and `isLoadingMore` to
  true, so "settled and `lastFetchOk`" is a correct test for a settled window.
- **D4 with `queueRefresh`**: `usePanelData`'s `.finally` drains the queue, and so does `subscribeWait` when another hook owns the
  request. The refresh survives the moment found in round 2.
- **D5** is atomic per key.
- **Requests**: one `runs/latest` and one `run-events` per connect. A plain load with no run sends nothing extra.
- **No endless loop** in one mount: a check needs a changed last succeeded run.

### Stated selection criterion
"close G1-G5; keep every HEL-1094/1174/1207/1392 rule; no extra request in the normal case."

### Prior change requests
- skeptic-design-1.md #1: "**`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.**" —
  RESOLVED (D0, probe 1.5, mutation "old write order").
- skeptic-design-1.md #2: "**Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most
  once".**"
  - Write order: RESOLVED (stated as "Accepted limit", which the request allowed).
  - Announced ids: RESOLVED (D3 keeps the set, and test 4.2 has "two runs announced live then reconciled"). D3's text for the
    reconnect path still leaves a hole; that is change request 2(b).
- skeptic-design-1.md #3: "**A card that subscribes after its rows settled, and after the run was handled, is never checked.**" —
  RESOLVED (D4 also checks when the pipeline id becomes known; spec scenario, test and mutation exist).
- skeptic-design-1.md #4: "**D3 contradicts the spec on cards that are already current.**" — RESOLVED (equal cards are skipped on every
  `reconcile` announcement).
- skeptic-design-1.md #5: "**"Absent" has two meanings.**" — RESOLVED (explicit `null` in D2, the spec and tasks 2.2/2.3).
- skeptic-design-2.md #1: "**D4's refresh is dropped in the exact case it exists for (G3), so the card still stays out of date.**" —
  RESOLVED (D4 requires `queueRefresh` for both "different" outcomes; probe 1.3 uses the real `usePanelData` and does not hide the
  order behind `act`; mutation in 4.5).
- skeptic-design-2.md #2: "**A reconnect still re-reads and announces to current cards, and D1 makes that more common.**" — RESOLVED
  (D3 "EVERY announcement made by `reconcile`"; spec scenario "Returning to a dashboard after a run"; test and mutation).
- skeptic-design-2.md #3: "**One run can be announced twice: by the comparison, then by its live event.**" — RESOLVED (the live path
  drops a run in the announced set; test and mutation).

### Criterion drift
Unchanged from round 2.

### Verdict: REFUTE

### Change Requests

1. **D4's check on mount judges an old rows window, so it announces an update on a plain return to a dashboard.** The previous check
   is per card mount, and "none yet counts as changed". `paginationState` outlives the card (nothing dispatches
   `resetPanelPagination`), and so do the announced set and the last succeeded run. So each remount compares the window left by the
   last visit. The "different and already announced" branch has no once-only limit. Two orders:
   - **Insight card, on every return.** The page opens and the ignored rows request names R0. R1 finishes and is announced live. Once
     the kind is known `usePanelData` never reads rows again, so the held run stays R0. The user leaves and returns with nothing new.
     The check finds R0 different from R1 and R1 already announced, and calls this card's refresh. That callback is
     `handleFanoutRefresh`, which also raises the spoken "updated" text. This repeats on every return and every desktop/phone remount.
     D4's claim that "the announced set keeps it to once per run" is false for this branch.
   - **The same Output on dashboards X and Y.** X's card holds R0. On Y, R1 is announced live and Y's card re-reads the shared
     metadata. The user returns to X, where the pipeline id is known at mount. Child effects run before the parent's, so the check
     sees the settled R0 window just before `usePanelData` replaces it. It announces on a plain open. It also sets
     `replayFullQueryRef`, so the mount sends the full last query instead of the stripped mount query. For a table with a saved
     sort or filter, `usePanelSortFilter` has already dispatched its own request, and the full replay skips the ownership wait: two
     rows requests instead of one.

   Required: say which windows the check may judge and how often. A window that this mount is about to re-read must not be judged,
   and a card whose window can never advance (insight) must be told at most once per run for the life of the page, not once per mount.
   Keep the needed case: a reusable window that is really behind a run nobody announced. Correct the insight sentence in D4. Add
   both orders to test 4.2 (no spoken update; one rows request for X, none for insight), with a mutation.

2. **The new concurrency of `reconcile` needs two guards that D1 and D3 do not state.** Today `reconcile` is awaited inside `connect`,
   so two can never overlap for one entry. With D1 they can.
   - (a) A stream that ends without a terminal event reconnects while the first `runs/latest` is still pending. The second connect
     handles R2, live or from its own read. The first answer, R1, then arrives. D1's rule says "when the stream handled a terminal
     event after the read started", which can be read as that connect's own stream, and it does not cover R2 learned from the second
     read at all. R1 is then applied: the baseline moves back and R1 may be announced. State that an answer is applied only if it
     belongs to the entry's newest connect and no terminal event was handled for the ENTRY since that read started. Test it.
   - (b) "Not in the announced set" is stated for the comparison and for the live path, but not for the existing reconnect path. After
     B and then A are announced live, the baseline is A. `runs/latest` names B, which differs from the baseline, so the existing path
     announces B again. State that no path announces a run already in the set (simplest: inside `announce`). Test 4.2 "two runs
     announced live then reconciled" must use this order, with a mutation for the reconnect path.

### Non-blocking notes
- The live path tells every card, also one whose held run equals the run (rows read after the record was written and before the event,
  during the gated writes). This is as today, but the criterion says "no extra notification when the cards' data is already current".
  Skipping equal cards there too would also let one `announce` serve both paths with one rule. Do that, or say why not.
- `PanelCardBody` does not receive `queueRefresh` today (its props omit it). Its hosts must pass it: `PanelCard`, `MobilePanelStack`
  and any other host. Name this in task 3.4.
- `terminalListeners` have no held run. If a metric's history was read before a run and its rows after it, the first observation is
  silent and the sparkline stays old. The window is not wider than today's, so I do not ask for a change. Add it to the limits.
- The reaper scenario "Healthy run whose own terminal write lands before its node writes" still has a title that its content denies.
- `TICKET_TYPE: feature` is explained by the orchestrator (it only separates design tickets from the rest); no action.
