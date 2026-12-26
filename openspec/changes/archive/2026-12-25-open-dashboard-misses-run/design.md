## Context

`pipelineRunFanout.ts` shares one `run-events` stream per pipeline between all cards. Events are not replayed. `connect()` awaits
`reconcile()` (`GET runs/latest`) and then opens the stream. A run that ends in between is in neither (G1). The server
registers a subscriber before it sends the response headers, and it publishes a terminal event only after the run's terminal
record is written (HEL-1366). So a run whose event was published before our subscription is terminal in a `runs/latest`
that is read after the stream has been accepted.

## Goals / Non-Goals

**Goals:** close G1 in the frontend only, keeping every HEL-1094/1174/1207/1392 rule.

**Non-Goals:** the other gaps named in the proposal (G2 to G5 of the full plan, HEL-2273).

## Decisions

**D1: read `runs/latest` after the stream is accepted.** A pipeline has *something to compare with* when a run id is known for it
OR a `runs/latest` read was answered for it, on this page. "Answered" is a page-level `Set` of pipeline ids: a 404 or a valid
body adds the pipeline, a network error, a 5xx or a malformed body does not. It lives beside the observed ids, is declared
for session reset, and is cleared by the same hook and by `resetRunBaselines()`. `connect()` becomes:
1. *Only when there is nothing to compare with*: read `runs/latest` first and adopt a terminal run silently, as today.
2. Open the stream. If it cannot be opened (not an abort), read `runs/latest` unless step 1 just did, then `scheduleRetry`: one
   read per failed attempt, as today.
3. Once the response is validated, start `reconcile()` as a comparison and read the stream at the same time (D3). An abort during
   any await returns at once, without a retry.

- `reconcile()` adopts silently when, before its own answer, there was nothing to compare with (no id known AND nothing answered);
  otherwise it treats a new terminal run as the existing reconnect rule does (for a `succeeded` one, through D5). A return seeds the known id (HEL-1392, HEL-1575) and
  an id known only from a live event counts (HEL-1174), so both still announce.
- A first read that found no run, or a run in progress, is an answer: the run that ends while the stream opens is announced.
  So is a pipeline's first run that ended while the user was away, as already happens for a pipeline with a known id.
- A run in progress is still never adopted, and `hasRunBaseline` still means a terminal id is known.
- If step 1 failed, step 3 is the first observation and adopts silently, as today.
- Rejected: only swapping the order. On a first connect the run would then be adopted silently, and nobody told.

**D2: adopted is not announced.** A module-level `Map` from run id to `"record"` or `"event"` holds the runs that were
announced and what announced them, cleared and declared like the observed ids. The live path drops an event only if its run is in
the map, instead of comparing with `lastObservedRunId`, with the one exception in D5 (a `succeeded` run announced from the
record). A run adopted silently whose event arrives later was recorded before
its chain finished, so its rows may have been stored after the cards read them: it is announced. A comparison never
announces a run in the map either; it only adopts it. That keeps "once per run" when two runs end close together and
`runs/latest` names the one already announced. An event without a run id always announces, as today.

**D5: a new succeeded run in the record waits for its event.** The backend writes the `succeeded` record while it is still storing
the rows; the event follows once they are stored. Measured on this machine (5 columns, 5 runs per size, raw output in
`red-run/record-to-event.txt`), record to event takes: 100 rows 3 to 5 ms; 5,000 rows 0.23 s, with three Outputs 0.68 s; 50,000
rows 2.2 s, with three Outputs 6.5 s. It grows with rows times Outputs, so it is not a rare few milliseconds. Announcing at once
would send the cards to old rows. Therefore, when a comparison finds a new `succeeded` run it does not announce it but keeps it
as the entry's one *pending* run, starts a timer of T = 2 s, and goes on to read the stream.
- *Its event arrives first*: the live path announces it and clears the pending run and its timer.
- *T passes*: it is announced from the record. In the case G1 is about, the event went out before we subscribed and never comes.
- *Its event arrives after that*: it is announced again. This is the one exception to "once per run", and it needs saying why:
  the event shows that rows may still have been being stored when the cards re-read, so their data may be old. No fixed T can cover
  every Output (6.5 s here, slower on a slower database), and dropping the event would leave the cards on old rows for good,
  in an order that works today. It can only happen for a run whose rows take longer than T to store.
- A newer succeeded run in the record replaces the pending one and restarts the timer; a live `succeeded` event of any run clears
  it. In both cases the cards are about to read rows that supersede the pending run's. Any other answer or event leaves the
  pending run alone, also across a reconnect: finding the same run again keeps the original deadline.
- The run id is recorded as observed only when the run is announced. `closeEntry` and the session reset clear the timer, so a
  user who leaves within T is told on the return.
- A `failed` run is announced at once: it stores no rows. Its own later event is dropped, as today.
- Rejected: only a timer (leaves large Outputs on old rows); no timer and only the exception (simpler, but then every run of
  0.2 to 2 s of storing would be announced twice, the first time too early); a longer T (delays every repair).

**D3: a comparison lives only as long as its stream.** (Amended during execution, after the round 7 review; see below.) The
comparison runs beside the stream and has its own `AbortController`. When its stream ends, for a terminal event, a drop or a
close, the comparison is aborted and its answer is never applied. Every end but a close reconnects, and the new connect
compares again, so nothing is lost. So an answer cannot arrive after a newer event was handled, two answers for one entry never
overlap, and a run cannot be un-observed by a late answer. The first read (step 1) and the read after a refused stream stay
awaited: no stream is open then.
- *Why amended:* the reviewed version read the stream only after the comparison had answered. Over HTTP/1.1 with 6 pipelines the
  6 streams hold every connection, the comparisons never get one, and no event was read: new rows arrived for 6 of 6 pipelines
  before the change and 0 of 6 after (`red-run/base-probe-rerun-6.txt`, `red-run/after-probe-6.txt`). Risks had named this and
  asked for the measurement. Aborting the comparison also frees its place in the connection queue.
- *Measured with this D3 (not enough):* new rows arrived for 5 of 5, 0 of 6 and 0 of 7 pipelines (before the change: 5 of 5,
  6 of 6, 3 of 7; `red-run/d3-*`). Events are now read, but on a reconnect D1 requests the new stream before the cards request
  their rows, so the stream takes the connection the ended one freed and the rows request never gets one. Confirmed by a
  diagnostic (reconnect delayed 500 ms: 6 of 6, `red-run/d3-diag-delayed-reconnect-probe-6.txt`). Hence D6.

**D6: after a terminal event the stream is reopened 500 ms later.** (Added during execution, after the round 7 review.) The cards
that were just told get to request their rows first. Before this change the `runs/latest` read before reopening had that side
effect. A run that ends within the 500 ms is found by the comparison once the stream is open, so nothing is lost; it is then
told by D5, about 2.5 s after it ended instead of at once. The delay uses the entry's existing retry timer, so `closeEntry`
clears it, and it does not touch the backoff counter. A stream that drops keeps its own backoff.
- Rejected: reading `runs/latest` before AND after reopening on every reconnect. It restores the old order but adds one request
  per run and pipeline.
- Why 500 ms: it is the value that was measured to work, not a tuned one. The cards ask for their rows as soon as they are told,
  so it only has to outlast one render on a slow machine, and it stays well below the 2 s of D5.
- The first update is not delayed: the cards are told when the event arrives, before the delay starts. When several pipelines end
  together, each entry has its own timer and reopens its own stream.
- Limit: it relies on the cards asking within 500 ms. It matters only when the connections are used up.
- *Measured with D6:* new rows within 20 s of their run: 5 of 5, 6 of 6, **0 of 7** (before the change: 5 of 5, 6 of 6, 3 of
  7). With 7, 6 cards do show their new rows by the end of the probe, one run late; main also ends at 6 of 7
  (`red-run/d3-d6-probe-*`, `d3-d6-end-probe-7.txt`, `d3-main-end-probe-7.txt`). The 7-pipeline bar set at first ("not worse than before") is not met. Accepted by the orchestrator
  and reported to the driver: it was already broken, it exists only over HTTP/1.1, and mending it needs one shared stream or a
  cap on open streams, which is a follow-up.

**D4: one place for notifying.** The notify code exists twice (live and reconcile). It becomes one `announce(status, runId)`:
`succeeded` invalidates the pipeline and calls `listeners` and `terminalListeners`; `failed` calls `terminalListeners`;
`dry_run` calls nobody.

## Cost

| connect | today | now |
|---|---|---|
| first on this page for a pipeline | 1 read, 1 stream | 2 reads, 1 stream |
| return, reconnect, retry | 1 read, 1 stream | 1 read, 1 stream |

One exception: while every `runs/latest` read fails and no id is known, a connect that opens its stream reads twice.
A return after a run finished while the user was away can also cost one more rows read per card of that pipeline: the answer
now usually arrives after the rows have settled, so the refresh it causes is no longer dropped by the in-flight guard.

The spec at its limit (`hel1774-modal-scroll-shell`, 90 of 90 in run 51824757211) opens only `/home`, `/pipelines`,
`/sources`, `/connectors` and `/settings`, where nothing subscribes to runs, so its count should not change. The groups that open
dashboards are at 51 or less. Both are to be measured. If any budgeted spec would pass its target, stop and report the number.

## Risks / Trade-offs

- A run found in the record is announced about 2 s and one round trip later than today on a return or reconnect. If the card reused a window it left
  less than 30 s ago, it shows the old rows for that long; a card that fetched on mount already has the new ones.
- For a run whose rows take longer than T to store, the cards re-read twice and the update is spoken twice (D5). With the
  stream down when the event is sent, the first, early announcement stands. That remainder of G5 needs the backend (HEL-2273).
- If the late event arrives while the rows read started by the timer is still running, `refresh()` drops it and the cards can keep
  old rows. That is G3 in a narrow window (HEL-2273).
- Over HTTP/1.1 (the dev server and e2e) a browser opens about 6 connections per host. With 6 or more pipelines on one
  dashboard the streams can hold all of them, so a comparison waits until a stream ends and G1 stays open there. Events on the
  open streams still arrive (D3). With 5 and 6 pipelines new rows arrive as before; with 7 they arrive later than before (D6).
- `runs/latest` names the newest run by start time, whatever its status, so a run that ends in the gap while a newer one is
  queued stays hidden (until that newer run ends, and for good if it fails, until the next successful run). The rule is as
  before, but D6 widens the gap in which it matters from about one round trip to 500 ms plus one. It belongs to HEL-2273.
- Tests whose mock never answers `run-events`, or that count or index the reads, describe the old order. Each changed mock or
  count is listed in `changed-files.md` with its reason. Notification counts stay as they are.
- `pipelineRunFanout.ts` is at 368 lines. If it would pass about 400, the run-memory code moves to a sibling module.

## Planner Notes

Scope set by the driver's ruling of 2026-12-25 (small plan, frontend only; the full plan is HEL-2273). The driver proposed the
pending run and its timer; the late-event exception was added here because of the measurement. The pipeline editor's `usePipelineRunEvents` is only
assessed and reported, not changed.
