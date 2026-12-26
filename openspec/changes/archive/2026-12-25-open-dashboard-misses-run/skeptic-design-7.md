## Skeptic Report — design gate (round 7, skeptic-design-7.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). Limited to the round 6 requests and decision D5 with what
it touches. Everything comes from reading code and tracing the planned rules against it. I ran no jest probe, started no server and
did not repeat the measurement. `openspec validate --strict` passes.

### What I verified (with evidence)

**D5's premise holds.**
- `RunSucceededWritesChain.scala`: `materializedWrites` (line 69) and the `succeeded` terminal write (229) start eagerly and run side
  by side. `succeeded` is published only after the whole chain (293-307, 317). So the record can precede the rows, and the event cannot.
- `red-run/record-to-event.txt` matches every number in design.md. The script takes the record's time from a 5 ms poll in the lane
  database and the event's time from the client, on one machine. That is precise enough for these sizes.
- `publishTerminalAfter` publishes once on success and on failure, with the same status, so a run recorded as `succeeded` never gets a
  `failed` event. Its only silent case is `RunNoLongerOpen`; the timer then covers a pending run.

**The exception to "not told twice" is justified.**
- It needs all of: a comparison found the run, 2 s passed, and the event came afterwards. That happens only when the chain after the
  record takes longer than 2 s. A normal load, return or reconnect never reaches it, and an event followed by a record read is still
  told once (the announced map).
- Dropping the late event would be a regression on a first connect. Today a run seen as `running` is announced by its event, after its
  rows are stored. On a return or reconnect today's code is worse: `reconcile` announces at once, records the id, and drops the event
  (`pipelineRunFanout.ts:248-259, 326`), so the cards keep the old rows.
- Two acceptance criteria conflict for such a run ("none twice for one run" and "does not leave the cards on old rows"). The frontend
  cannot meet both when storing takes longer than any fixed wait. Correct rows with a second "updated" is the right side to choose.
  The spec delta states the exception in the requirement that it changes.

**The rules hold with the pending run.** Orders traced:
- *HEL-1174*: a run finished in a reconnect gap is pending, then told after 2 s. A running run is still never adopted. A run known only
  from a live event counts as something to compare with.
- *HEL-1392 / 1575*: a return starts from the known or seeded id, so it compares. The pending id is not recorded, so leaving within 2 s
  keeps the old id and the next return tells. `hasRunBaseline` and the warm capture see only told or adopted runs.
- *HEL-1207*: failed runs reach `terminalListeners` at once; dry runs reach nobody.
- *HEL-1094, plain load*: step 1 adopts silently, step 3 finds the same id, nothing is told.
- *Pending P, live success of Q*: P is cleared. If P is still the newest run, the reconnect finds it again, because it was neither
  recorded nor announced. P is told once.
- *Pending P, live failure of F*: P stays and is told by its timer. The known id then moves back to P, the next read names F, and F is in
  the map, so it is only adopted.
- *Timer during a reconnect*: a comparison that answers later finds the run known or in the map. No second notice.
- *Leave after T, before the event*: if the return subscribes before the event, it is told again (the map lives per page). If the event was
  sent while away, the early notice stands. Risks says so ("With the stream down when the event is sent").
- D3 still holds. The timer reads nothing; it only announces, so it cannot apply an old answer over a newer one.

### Stated selection criterion
"close G1 in the frontend only, keeping every HEL-1094/1174/1207/1392 rule."

### Prior change requests

Rounds 1 to 5 review the withdrawn plan (held runs, `lastSucceededRunId`, the cards' own check, a run counter, backend changes). Its scope
was reduced in `ticket.md`; `events.jsonl` does not record that ruling, only two "extend-design-gate" answers. I rely on `ticket.md`.
- skeptic-design-1.md #1: "**`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.**"
  - Opening order: RESOLVED, no longer applies (field removed). What remains is a run recorded before the first look, a G2 case named in
    the proposal.
  - Stream already open: RESOLVED by D5 (event within T, or the late event told again).
- skeptic-design-1.md #2: "**Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most
  once".**"
  - Write order: RESOLVED, no longer applies (no rows-to-run comparison).
  - Announced ids: RESOLVED (D2's map; spec scenario "Two runs end close together").
- skeptic-design-1.md #3: "**A card that subscribes after its rows settled, and after the run was handled, is never checked.**" — RESOLVED,
  no longer applies: G2, out of scope, as today.
- skeptic-design-1.md #4: "**D3 contradicts the spec on cards that are already current.**" — RESOLVED: the spec no longer promises this
  per card, and Cost states the extra rows read.
- skeptic-design-1.md #5: "**"Absent" has two meanings.**" — RESOLVED, field removed.
- skeptic-design-2.md #1: "**D4's refresh is dropped in the exact case it exists for (G3), so the card still stays out of date.**" —
  RESOLVED, no longer applies (that check is gone; G3 is out of scope). See note 1 for its small meeting point with D5.
- skeptic-design-2.md #2: "**A reconnect still re-reads and announces to current cards, and D1 makes that more common.**" — RESOLVED: needs
  held runs, out of scope; the effect is now stated under Cost.
- skeptic-design-2.md #3: "**One run can be announced twice: by the comparison, then by its live event.**" — RESOLVED: the live path drops a
  run in the map (D2). The one exception (D5) is deliberate, in the spec, and judged above.
- skeptic-design-3.md #1: "**D4's check on mount judges an old rows window, so it announces an update on a plain return to a dashboard.**"
  (insight card; the same Output on two dashboards) — RESOLVED, both no longer apply (no check on mount).
- skeptic-design-3.md #2: "**The new concurrency of `reconcile` needs two guards that D1 and D3 do not state.**"
  - (a) late answer: RESOLVED, `connect()` stays sequential (D3), also with the timer.
  - (b) announced set on the reconnect path: RESOLVED (D2: "A comparison never announces a run in the map either").
- skeptic-design-4.md #1: "**D4 treats "different" as "behind", but the last known run can be OLDER than the card's rows.**" (return visit,
  poll, retention, tests) — RESOLVED, all no longer apply (no such comparison).
- skeptic-design-4.md #2: "**D4 does not say whether the "already announced" branch speaks, and one reading announces a run twice in G3
  itself.**" — RESOLVED, no longer applies (branch removed). Risks states when D5 speaks twice.
- skeptic-design-5.md #1: "**D4 compares with a number the rows request cannot look up on the first load of an Output.**" — RESOLVED, no
  longer applies (no number).
- skeptic-design-6.md #1: "**D1's new definition of "first observation" silences the return visit and some reconnects.**"
  - Return: RESOLVED. D1 adopts silently only with "no id known AND nothing answered", and says a return seeds the known id.
  - Id known only from a live event: RESOLVED. D1 names it; task 3.1 has the order; task 3.3 has "first observation decided by
    "answered" alone".
- skeptic-design-6.md #2: "**"None on a return or a reconnect" is false for a pipeline that has no terminal run yet.**" — RESOLVED with
  option (a). "Answered" is a page-level set, declared and cleared like the observed ids (D1). Proposal, Cost and spec agree, with the
  "every read fails" exception under Cost. Task 3.1 tests the return to a never-run pipeline (one read) and the first run finished while
  away (told once); 3.3 has "kept per entry".
- skeptic-design-6.md #3: "**Risks does not state two changes in existing behaviour.**"
  - Return after a run finished while away: RESOLVED. Cost states the extra rows read; tasks 1.5 and 3.5 count it.
  - Dashboard opened while a run is in progress: RESOLVED by D5, which removes the regression instead of only stating it.

### Criterion drift
Unchanged from round 6: G1 only, frontend only, the same rule set. D5's exception narrows "not told twice" for one case and is justified
above, so it is a `refinement`, not a `substitution`.

### Verdict: CONFIRM

The plan closes G1. All three round 6 requests are resolved. D5 bends one rule in one stated case, where keeping the rule would leave old
rows on the screen. Nothing below blocks execution.

### Non-blocking notes
1. The late event can be lost in one narrow case. `refresh()` does nothing while a rows read is in flight (`useRefreshQueue.ts`), so an
   event that arrives while the read started by the timer is still running is dropped, and the cards can keep old rows. This is the
   known gap G3, but the timer creates the read. It needs the event to land within one rows read after T. On a return or reconnect today
   every such run ends that way, so it is still an improvement. Add one sentence to Risks and carry it into HEL-2273.
2. "The event proves that rows were still being stored" is slightly too strong. The event also waits for alert evaluation, schemas and
   other writes. A second notice can therefore come with rows that were already current. Harmless; say "may still have been".
3. Several existing tests expect the notice within one flush (for example `pipelineRunFanout.remount.test.ts`, "notifies a resubscriber
   ..."). They now need fake timers or the run's event. Under C2 their counts stay the same. Task 3.2 names only the order and the extra
   read; list the 2 s wait as a reason too, and assert "not told before T" where a test moves the clock.
4. The spec's "or after 2 seconds" reads as measured from the comparison. Restarting the timer because a reconnect names the SAME pending
   run would delay the notice without end on a flapping stream. D5 excludes that ("any other answer ... leaves the pending run alone, also
   across a reconnect"). Let the reconnect test in 3.1 check that the original deadline is kept.
5. The PR text should name the exception to "none twice for one run", because it departs from the literal acceptance criterion.
