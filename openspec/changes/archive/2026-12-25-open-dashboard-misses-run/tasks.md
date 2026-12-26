## Standing Constraints

- [C1] Red first: each gap has a probe that controls the order, run on unmodified main code and saved verbatim before the fix.
- [C2] No assertion about how many notifications happen is weakened; request counts change only by the one read in design.md; every changed mock or count is listed with its reason.
- [C3] The e2e test `hel1575-dashboard-tabs-dot-away` and its helper are not changed.
- [C4] Frontend only: no backend, API, schema or migration change.

## 1. Probes on unmodified main code (saved verbatim and committed as .txt)

- [x] 1.1 Jest G1: first connect, reconnect, and first ever run (404, and in progress), a run ending while the stream opens; red
- [x] 1.2 Jest D2: the event of an adopted run arrives later; red
- [x] 1.3 e2e spec (new, own users) that holds the `run-events` request until a run has ended, first connect and return; red
- [x] 1.4 Baseline: at least 20 repeats of `hel1575-dashboard-tabs-dot-away`, 2 workers
- [x] 1.5 Baseline request counts: `hel1774` shell and dashboard groups, `hel1392`, a dashboard with 7 pipelines
      (also: do events still arrive), and a return after a run that finished while away (rows reads included)
- [x] 1.6 Read and probe `usePipelineRunEvents` for the same gap; report only

## 2. Frontend

- [x] 2.1 `connect()` as in D1 and D3, with the page-level "answered" set
- [x] 2.2 Announced set (D2) and the single `announce` (D4)
- [x] 2.3 The pending run and its timer (D5)
- [x] 2.4 Correct the outdated comments (one subscriber per pipeline; the order); keep the file under about 400 lines

## 3. Tests

- [x] 3.1 Probes green; guards: plain load, once per run, running run not a baseline, two runs close together, failed and dry runs,
      refused stream reads once per attempt, unsubscribe during each await, id known only from a live event (both first reads
      failed) then a run in the reconnect gap, return to a never-run pipeline (one read), first run finished while away (told once)
      D5: the event within T (told once, not before the event); no event (told once, after T); the event after T (told again); a
      newer run replaces the pending one; a live event of another run clears it; a failed run at once; the pending run survives a
      reconnect; unsubscribe and session reset within T leave no timer, and the return tells
- [x] 3.2 Existing fan-out tests updated for the order and the one extra read, each with its reason
- [x] 3.3 Mutations, each turning a named test red: old order; swap only (no first read); "answered" set only by a terminal run;
      first observation decided by "answered" alone; "answered" kept per entry; live path
      comparing with the last observed id; comparison ignoring the announced runs; second read also on a
      reconnect; announcing from the record at once; dropping the late event; no timer; timer not cleared on close; run id
      recorded as observed while pending
- [x] 3.4 Real app, one large Output (50,000 rows): open the dashboard while its run is storing rows; the new rows show at the end
- [x] 3.5 `hel1575` at least 20 repeats, 2 workers; `hel1094`, `hel1643`, `hel1392`; request counts again

## 4. Amended D3 (the comparison beside the stream)

- [x] 4.1 Jest, red on the committed code first: an event is handled while the comparison never answers
- [x] 4.2 `connect()` as in the amended D3; comparison aborted when its stream ends
- [x] 4.3 Jest: a late answer after a terminal event, after a drop and reconnect, and after a close changes nothing; mutation: the
      comparison not aborted (or its answer applied anyway) turns a named test red
- [x] 4.4 D6: reopen 500 ms after a terminal event; jest: not earlier, a run ending in the delay is told once, a close in the delay
      leaves no timer and opens nothing; mutations: no delay, timer not cleared; the 6-pipeline e2e guard green
- [x] 4.5 Merge `origin/main`; repeat the 5, 6 and 7 pipeline probe, the large run, `hel1575` 20 times, `hel1094`, `hel1643`,
      `hel1392`, `hel1774` counts and the new e2e spec
