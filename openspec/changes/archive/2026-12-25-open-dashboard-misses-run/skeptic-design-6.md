## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). This is a new, smaller plan: G1 only, frontend only.
Everything below comes from reading code and tracing the planned rules against it. I ran no jest probe and started no server.
`openspec validate --strict` passes.

### What I verified (with evidence)

Claims that hold:
- **G1**: `connect()` awaits `reconcile()` and then fetches `run-events` (`pipelineRunFanout.ts:266-272`).
- **Server order**: `PipelineRunStreamRoutes` calls `registry.subscribe` (pre-materialized and registered) before `complete(...)`.
  Every terminal event carries a `runId`, also across instances (`PipelineRunNotifyBus.encodePayload`). So a run whose event went
  out before our subscription is terminal in a `runs/latest` read after the headers.
- **The order closes G1** on a first connect (step 1 finds an old run, a 404 or a run in progress), once change request 1 is applied.
- **D3, no discard rule needed**: true. One entry has at most one `connect()` at a time: the next one starts only at the end of the
  previous one or from its retry timer. A closed entry is aborted and a resubscribe makes a new entry. Events wait in the stream.
- **D2**: no path announces one run id twice. Two events on either side of a comparison are two runs, told once each. A running run
  is still never adopted. A dry run tells nobody.
- **D2's new announcement** (adopted silently, event later) does not happen today. It is justified, and stated in the design.
- **Budget spec**: the `shell` group opens only `/home`, `/pipelines`, `/sources`, `/connectors` and `/settings`
  (`modalScrollExtent/cases.ts`), and the fan-out's subscribers are all dashboard hooks. The count should not change there.
- **Refused stream**: one read per attempt, as today.
- **`usePipelineRunEvents`** subscribes first and reads the record afterwards, but only on a reconnect with a known run id. Report-only
  (task 1.6) is right.
- **Test isolation**: `jest.setup.ts` calls `resetOutputFreshness()` before each test, so the announced set will not leak between tests.

Claims that are false or contradictory: see the change requests.

### Stated selection criterion
"close G1 in the frontend only, keeping every HEL-1094/1174/1207/1392 rule."

### Prior change requests
The earlier plan (D0 to D5, held runs, the cards' own check, `lastSucceededRunId`) is withdrawn. A request about a removed mechanism
no longer applies. The scope ruling is stated in `ticket.md` and by my caller. `events.jsonl` does not record it: the only
`escalation.answered` there is "extend-design-gate". I rely on `ticket.md` for it.
- skeptic-design-1.md #1: "**`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.**" —
  RESOLVED: the field is gone. The remaining fact (a record can precede its rows) is G5, named out of scope. The Risks text about it is
  incomplete; see change request 3.
- skeptic-design-1.md #2: "**Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most
  once".**"
  - Write order: RESOLVED, no longer applies (no rows-to-run comparison).
  - Announced ids: RESOLVED (D2 keeps a set; spec scenario "Two runs end close together").
- skeptic-design-1.md #3: "**A card that subscribes after its rows settled, and after the run was handled, is never checked.**" —
  RESOLVED, no longer applies: this is a G2 case, out of scope, and as today.
- skeptic-design-1.md #4: "**D3 contradicts the spec on cards that are already current.**" — RESOLVED: the new spec no longer promises
  this per card. The effect on a return is not disclosed; see change request 3.
- skeptic-design-1.md #5: "**"Absent" has two meanings.**" — RESOLVED, the field is gone.
- skeptic-design-2.md #1: "**D4's refresh is dropped in the exact case it exists for (G3), so the card still stays out of date.**" —
  RESOLVED, no longer applies (G3, out of scope).
- skeptic-design-2.md #2: "**A reconnect still re-reads and announces to current cards, and D1 makes that more common.**" — RESOLVED as a
  behaviour request (it needs held runs, which are out of scope). Its second half is still true of the small plan and is not stated
  anywhere; change request 3 asks for the text only.
- skeptic-design-2.md #3: "**One run can be announced twice: by the comparison, then by its live event.**" — RESOLVED (D2, live path).
- skeptic-design-3.md #1: "**D4's check on mount judges an old rows window, so it announces an update on a plain return to a
  dashboard.**" (insight card; the same Output on two dashboards) — RESOLVED, both no longer apply (no check on mount).
- skeptic-design-3.md #2: "**The new concurrency of `reconcile` needs two guards that D1 and D3 do not state.**"
  - (a) late answer: RESOLVED, no longer applies (sequential; checked above).
  - (b) announced set on the reconnect path: RESOLVED (D2: "A comparison never announces an id in the set either").
- skeptic-design-4.md #1: "**D4 treats "different" as "behind", but the last known run can be OLDER than the card's rows.**" (return
  visit, poll, retention, tests) — RESOLVED, all no longer apply (no such comparison).
- skeptic-design-4.md #2: "**D4 does not say whether the "already announced" branch speaks, and one reading announces a run twice in G3
  itself.**" — RESOLVED, no longer applies.
- skeptic-design-5.md #1: "**D4 compares with a number the rows request cannot look up on the first load of an Output.**" — RESOLVED, no
  longer applies (no number).

### Criterion drift
Was "close G1-G5; keep every HEL-1094/1174/1207/1392 rule; no extra request in the normal case." Now G1 only, frontend only, with one
stated extra read. `refinement`: a narrower scope, set in `ticket.md`, with G2 to G5 named as remaining. The rule set to keep is the
same. The cost part moved into the acceptance criteria ("none on a return or a reconnect") and is checked in change request 2.

### Verdict: REFUTE

The approach is right and small. Three points need text changes; none adds a mechanism.

### Change Requests

1. **D1's new definition of "first observation" silences the return visit and some reconnects.** D1 says "first observation" is "no longer
   'no id observed' but 'no `runs/latest` read has been answered for this entry yet' (a boolean on the entry ...)". Taken as written:
   - *Return*: `closeEntry` deletes the entry, so a return makes a NEW entry with the flag false and `lastObservedRunId` seeded from the
     page map. Step 1 is skipped because an id is known. Step 3 is then the entry's first answered read, so R2 is adopted silently. That
     breaks HEL-1392 D5 (`pipelineRunFanout.remount.test.ts`, "notifies a resubscriber about a run that finished while nobody was
     subscribed"), HEL-1575's `seedObservedRun`, and the plan's own reconnect scenario.
   - *Id known only from a live event*: both first reads fail (5xx), R1 arrives live, the entry reconnects and R2 finished in the gap. The
     flag is still false, so R2 is adopted silently. Today it is announced (HEL-1174). No existing test covers this order.

   Required: define it as "no run id is known AND no read was answered". Add the second order to test 3.1, and add to 3.3 the mutation "first
   observation decided by the flag alone".

2. **"None on a return or a reconnect" is false for a pipeline that has no terminal run yet.** The flag is on the entry and dies with it. A
   pipeline whose latest run is a 404 or still in progress records no id, so every return does step 1 again: 2 reads, each time. (A
   reconnect after both first reads failed also costs 2, which is rare.) This contradicts the acceptance criterion, the proposal, the
   Cost table and the spec's "A return to a dashboard ... SHALL issue one latest-run read". The spec text ("When nothing was read for the
   pipeline earlier") also describes page-level memory, not entry-level. Choose one and make all four texts agree:
   - (a) Keep "an answer was received" per pipeline for the life of the page, reset and declared like the observed ids. A return then
     costs one read and G1 is closed for it. A first run that finished while the user was away is announced on the return, as already
     happens for a pipeline with a known id. This meets the criterion as written, so I recommend it.
   - (b) Keep the flag on the entry and state the exception. That changes an acceptance criterion, so the driver has to agree.

   Add a request-count test for a return to a never-run pipeline, and for (a) the notification count of a first run that finished while away.

3. **Risks does not state two changes in existing behaviour.** Text only, no code:
   - *Return after a run finished while away* (R1 known, rows no longer reusable): today `runs/latest` goes out at about the same time as
     the rows request, so the refresh it triggers is often dropped by `inFlightRef` (`useRefreshQueue.refresh`). Now the answer comes one
     round trip later, usually after the rows have settled. Each card of that pipeline then reads its rows a second time although they
     are current. "Noticed one round trip later" hides this. State the extra rows read under Cost, and include this return in the 1.5
     and 3.4 counts.
   - *Dashboard opened while a run is in progress*: Risks says the early announcement (record written, rows not yet) "is today's
     behaviour on a reconnect". It is new on a first connect. Step 1 sees `running`, the record becomes `succeeded` before its rows are
     stored, step 3 announces it, the cards read old rows, and the event is dropped. Today this order works, because the event
     announces the run after its rows are stored. In exchange, the order where step 1 itself reads such a record is now repaired by
     D2. The exposure is still one read per connect, so I accept it as part of G5, but the text has to say it.

### Non-blocking notes
- G1 stays open in one overlap: `runs/latest` returns the newest run by `startedAt`, any status. If R1 succeeds in the gap while a newer R2
  is queued, R1 is hidden, and if R2 then fails or is a dry run the cards are not told about R1. This is as today. Add it to the limits.
- Over HTTP/1.1 (the Vite dev server and e2e) a browser allows about 6 connections per host. With 6 or more pipelines on one dashboard
  the streams can take all of them, and every step 3 read then waits. No stream is read meanwhile, so not even the open ones deliver
  events. Today those open streams still deliver. The "several pipelines" baseline in 1.5 should use more than 6 and be repeated in 3.4,
  or the limit should be named in Risks.
- `resetRunBaselines()` must clear the announced set too (and the page-level flag, if 2(a) is chosen).
- On an abort during step 3, return without `scheduleRetry` and without reading. Task 3.1 covers this ("unsubscribe during each await").
- The file header says "exactly ONE subscriber per `pipelineId`"; that has been outdated since HEL-1168. Task 2.3 covers it.
