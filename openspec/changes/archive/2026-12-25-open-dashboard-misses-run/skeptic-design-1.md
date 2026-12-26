## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at d398d6561446ca3c7d00fd19c2314d32dede6811 (artifacts uncommitted). Everything below comes from reading code. I ran no
tests and no servers.

### What I verified (with evidence)

Claims that hold:
- **G1**: `pipelineRunFanout.ts` `connect()` awaits `reconcile()` before it fetches `run-events`.
- **G2**: `reconcile()`'s `isFirstObservation` branch records the run and tells nobody.
- **G3**: `useRefreshQueue.refresh` returns when `inFlightRef` is true, and `PanelCardBody` passes `refresh`, not `queueRefresh`.
- **G4**: `PipelineRunRegistry.subscribe` does `computeIfAbsent` then `add`; `broadcastLocal` iterates, then `refs.remove`. The D5
  fix (add inside `compute`, remove before iterating) closes it, because both are atomic per key.
- **Server registration order**: `PipelineRunStreamRoutes` calls `registry.subscribe`, which pre-materializes and registers,
  before `complete(...)`. A client that has the headers is registered.
- **Request count**: one `runs/latest` plus one `run-events` per connect, as today, refused streams included.
- **Discard rule (D1)**: sound. Each terminal event starts a new `connect()`, which reconciles again.
- **D4 does not loop**: a second refresh needs a newly recorded succeeded run.

Claims that are false:
- **"node snapshots are written before that [terminal write] (HEL-1366)"** (design.md, Context). In
  `RunSucceededWritesChain.scala`, `val materializedWrites` (line 69) and `val updateRun = writeTerminal(runId, "succeeded", now, ...)`
  (line 229) are both started eagerly and run concurrently. The `for` at line 293 only awaits them. HEL-1366 orders the EVENT after
  the whole chain; it does not order the `succeeded` row after the snapshots. `PipelineRunLifecycleOps.runGuardAction` says so:
  "that write is an eager sibling of the node fold, so on a healthy run it can commit before a node's write". `LateFinisherRunSpec`
  has a test for that order: "a healthy run whose own succeeded terminal write commits before its node writes".
- **"the one that finished last wrote the rows"** (D2). `completed_at` is `val now = Instant.now()` at line 52, the start of the
  write chain. It is not the time the snapshots were committed.

Not verified: the reading of the three CI traces. I did not open the artifacts. The code supports the conclusion for G1.

### Stated selection criterion

none stated as a single criterion. The nearest text is the Goals line: "close G1-G4; keep every HEL-1094/1174/1207/1392 rule; no
extra request in the normal case."

### Verdict: REFUTE

### Change Requests

1. **`lastSucceededRunId` can name a run whose rows are not written yet, so the original bug remains.** D2 and the
   `panel-run-refresh` requirement "the rows are never older than the run named" rest on the false claim above. Reading the id before
   the rows does not help while `succeeded` can commit before the snapshots. Two failing orders:
   - *Opening*: run R1's `succeeded` row commits. The card reads its rows: the response names R1 and holds the old data. The snapshots
     commit and the event is published before the stream opens. `runs/latest` names R1, the held run is R1, they are equal, and the
     baseline is adopted silently. The card stays out of date.
   - *Stream already open*: `reconcile()` reads R1 as `succeeded` while its snapshots are still being written, and adopts or announces
     it. The cards read old rows labelled R1. The live R1 event then arrives and is dropped as a duplicate. D4 sees equal ids. The card
     stays out of date. The dedup half of this exists today. The plan must close it, because the criterion says "always".

   The window lasts as long as the snapshot writes, so it is wider for large Outputs. Correct the Context claim and choose a mechanism
   that holds. Two candidates to assess:
   - Start the `succeeded` write only after the node fold has settled. This changes ordering that HEL-1511/1518/1541/1564 tests rely
     on, including what happens when a node write fails, so the design must say what happens to each.
   - Take the rows' run id from something committed in the same transaction as the snapshot. `output_snapshot_history.run_id` is
     written that way when the history repository is wired; check retention and unwired cases. The client must then also not treat a
     run as observed before its rows are readable.

   Add a backend probe that holds the node fold open after the terminal write commits (`LateFinisherSpecBase` already has the hook), a
   matching client-order test, and a mutation for it.

2. **Overlapping runs: `completed_at` order is not write order, and "last announced id" does not give "at most once".** Overlap is
   possible (`findActiveRunInternal`: "Several runs of one pipeline CAN be open at once").
   - Run A stamps `completed_at` first but commits its snapshots after run B. A's rows are the stored ones, yet `lastSucceededRunId`
     is B before and after A lands. A card that read B's rows while the dashboard was opening is judged current and misses A.
   - D3 promises "at most once per page lifetime" but keeps only the last announced id. After B then A are announced live,
     `runs/latest` names B, which no longer matches the last announced id. A card whose held run is not B gets B announced again.

   Define the ordering so that it follows the snapshot writes, or state overlapping runs as an accepted, bounded limit and correct
   the D2 rationale and the spec wording. Either way, keep enough announced ids to meet "at most once", and test A/B overlap on the client.

3. **A card that subscribes after its rows settled, and after the run was handled, is never checked.** Rows and Output metadata are
   separate requests, and `usePanelRunRefresh` can only subscribe once the metadata gives it a `pipelineId`. Order: card B reads
   rows (R0). R1 finishes. Card A, on the same pipeline, connects and R1 is adopted or announced. Card B's metadata arrives and it
   joins the existing entry, so no new connect or reconcile runs. D3 compares only after a reconcile, and D4 only "when a held run
   settles", which for B happened before it had a pipeline. B stays out of date until the next reconnect at the earliest. Require the
   same comparison at subscription time, add a scenario to the spec, and add a red probe and a mutation.

4. **D3 contradicts the spec on cards that are already current.** D3 announces to every listener when "at least one listener's held
   run is known and different". The spec says a card whose rows already reflect the run SHALL NOT be notified, re-read its rows or
   announce an update, and the acceptance criterion says "no extra notification when the cards' data is already current". With two
   cards on one pipeline whose reads fall either side of the run, D3 re-reads the current card and announces an update for it. Either
   skip listeners whose held run equals the announced run (and say what `invalidatePipeline` and `terminalListeners` do then), or
   narrow the spec and justify it against the criterion. Test two cards, one behind and one current.

5. **"Absent" has two meanings.** The spec omits `lastSucceededRunId` when no succeeded run exists. D3 stores a missing value as
   `null`, meaning "no succeeded run existed yet", and also says an absent field (older backend) "disables the comparison and leaves
   today's behaviour". The client cannot do both. During a rollout, rows from an old instance and `runs/latest` from a new one give
   `null` against R, which announces on a plain page load. Send an explicit `null` for "none", so that absent always means unknown, or
   drop the rollout claim and state the effect. Update the spec scenarios and `output-rows-response.schema.json`, which has
   `additionalProperties: false`.

### Non-blocking notes

- D4's "announced it (D3)" applies to any known id that differs, including one OLDER than the card's rows (rows name R2 while the
  fan-out still knows R1). That announces R1, then R2 when its event arrives: two announcements for one run. The Risks section calls
  this one redundant re-read. Say that it is also an extra spoken update.
- An `insight` panel's window comes from its one ignored first request and is never re-read, so its held run stays old. It does not
  loop, but it can be the "different" listener that triggers an announcement. Consider treating it as unknown.
- D3 must compare before `reconcile()`'s early return on `data.id === entry.lastObservedRunId`. Otherwise a succeeded run hidden
  behind an already observed failed run is skipped.
- Opening streams first takes HTTP/1.1 connections earlier in dev and e2e (typically 6 per host). Include a dashboard with several
  pipelines in the 4.5 measurement.
- `workflow-state.md` has `TICKET_TYPE: feature`, but this is a High bug. Check that no bug-specific gate is skipped because of it.
- D6 is fine as a probe-and-report task: `usePipelineRunEvents` reconciles only on a reconnect, as the design says.
