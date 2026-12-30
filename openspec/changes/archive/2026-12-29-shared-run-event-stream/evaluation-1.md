## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 961238ce5ed467922ad768369dc33316637c0b11, against base 43f1d4a9e (resolved live).
The load question (C4) is parked with the owner and is not judged here.

### Phase 1: Spec Review — FAIL
Issues:
- Lost run. The specs `pipeline-run-sse` ("announce each ... if it was not known before") and `panel-run-refresh` ("a run that
  finishes in between SHALL be announced with the next refresh") are broken when all cards of a pipeline leave and return within the
  150 ms settling wait. See change request 1.
- "A read refused by the cap never shows an error" holds for the cards, but pages other than the dashboard can now fail or wait
  because their reads are taken into the dashboard's joint request. See change request 2.
- Everything else asked for in the ticket is addressed in code and covered by tests or measurements: access per pipeline and per joint
  read, 5 s and 15 s limits, 20 streams, 1,200 reads with a burst of 200, unchanged single-pipeline route, no migration or setting.
- Open point of the executor, checked: that a return within 30 s sends no joint request is indirectly held. Removing the
  metadata carry-over fails 11 tests.

### Phase 2: Code Review — FAIL
Evidence:
- Read from the gate records, not re-run: on 961238ce5 lint, typecheck, format, schemas, test-rules, scala-quality, build and jest
  (1441 frontend suites, 14385 tests) all exit 0. On 864c6eaeb `backend-affected`: 506 tests, 0 failed; no backend file changed after
  it. On 67bbd2faa `e2e-affected`: 193 passed, 104 skipped (opt-in matrix specs and measurement specs), 0 failed; only one jest file changed after it.
- My own runs, in a throwaway worktree of 961238ce5: the affected jest files (203 tests, pass); 14 deliberate faults, 12 caught.
  Of the other two, one changes nothing observable (the gate stays shut either way), and one is a real gap: removing
  `else stream.forgetOpened()` in `pipelineRunFanout.ts` fails no test.
- NOT done: my own backend spot check. sbt and the lane database stayed reserved (see Phase 3).
- Nine probe tests of mine, 8 fail: raw output in
  `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/eval-probe-output.txt`, sources beside it
  (`evalProbe.test.ts.txt`, `evalProbe2.test.ts.txt`). The passing one is the control (a return after 400 ms). Of the 8, the test
  "refused by the cap" in the second file is artificial (it keeps the pipeline watched) and is not used as a finding.
- Backend read in full: no defect found in the access state, registry, budget, places or release of slots. Every file is under 400 lines
  (`ApiRoutesTree.scala` has 399).

### Phase 3: UI Review — NOT RUN
Ports 7708 and 10615, the lane database and sbt were reserved until `trial-done` existed. I waited about 1 h 45 min; the file never appeared,
`trial-logs/` stayed empty and nothing listened on either port. So these remain unchecked by me: the running app in both themes at
1280 and 390 px, phone stack, story groups, console errors, live access removal and sign-out, and the old route on a live server.
I only looked at the executor's two screenshots of "Updates delayed" (dark 1280, light 390): the words fit and the old rows stay.
A ready probe for all of it is `/home/matt/Development/helio/.concertino/scratch/HEL-2276/probes/eval-ui-probe.mjs`.
Phase 3 must be run in the next cycle; this report does not clear it.

### Overall: FAIL

### Change Requests
1. **A finished run is lost when the cards leave and come back within 150 ms** (`frontend/src/features/panels/services/pipelineRunFanout.ts`,
   `closeEntry`). It drops the runs that wait at the gate and the one waiting its 2 s for the event (`dropWaiting`, `clearPendingRun`), counting on
   the next snapshot to name them. When the same set is watched again before the stream settles, `apply()` in `runEventStream.ts` sees the same key and
   opens nothing, so there is no snapshot. A window crossing the phone/desktop width does this in one step: both the cards and the meta row
   unmount and mount. The rows' generation was not raised either, so `isReusable` lets the new cards show the old rows, with no hint, until the next run.
   With a refused batch waiting, runs can wait for up to a minute, so the window is not small. Proven: same tick and 100 ms: 0 calls instead of 1;
   the same for a succeeded run found in the snapshot.
   Fix: when `closeEntry` drops a waiting or pending run, make the next settle open a new stream (as `forgetOpened` does), or keep what waits across
   such a return. A failed run found in the snapshot is already marked known by `adoptRun` when it is queued: it must not be lost either.
   Tests: leave and return in the same tick and after 100 ms, with a waiting run and with a pending one; and a test that fails without
   `forgetOpened()` (an event that arrives while nobody watches the pipeline, then a return within the settling wait).
2. **Reads of other pages are taken into the dashboard's joint request, then cancelled** (`frontend/src/services/runReadBatch.ts` `runReadGet` /
   `cancelRunReads`; `pipelineService.ts` `getPipelineById`; `outputService.ts` `getOutputById`). For 500 ms after a run, ANY caller joins. A
   user who clicks from the dashboard to that pipeline in that time has the page's own `fetchPipelineById` joined, and 150 ms after the
   dashboard is left `cancelRunReads` rejects it if the answer is not there yet (50 ms collecting, so any answer slower than about 100 ms).
   The pipeline page then shows "Failed to load pipeline." and does not retry by itself (`usePipelinePageLoad.ts`: "Do not auto-retry a failed fetch").
   Proven with the real slice: status `failed`. The same happens to `fetchOutputMeta` for the Home shelf (`CanceledError`), and
   `usePipelineOwnership.ts` keeps a cancelled read as "not the owner" for the whole session.
   Fix: only reads that the dashboard's cards and meta row make may join; every other caller must send its single request, and a read somebody still
   needs must never be cancelled because the dashboard was left. A cancelled read must not be remembered as an answer in `usePipelineOwnership`.
   Tests: the pipeline page's read right after a run and a leave ends as `succeeded`; the same for the Home shelf; the same during the opening window.
3. **"Updates delayed" stays after the refresh it belonged to is gone** (`runReadBatch.ts`). `cancelRunReads` clears the notice only when the
   waiting batch empties, not when the repeated batch is already on its way and is aborted; `send`'s `catch` (network error) does not clear it
   either. The words then stay, on any dashboard, until some later joint refresh succeeds, which on a dashboard that seldom runs can be hours.
   Proven: still shown 60 s after leaving. Fix: clear the notice whenever no refused batch is waiting or being repeated any more; add a test for both paths.

### Non-blocking Suggestions
- `announcedRuns` and `adoptedRuns` (`pipelineRunMemory.ts`) grow by one id per run for as long as the page is open. With 10 pipelines every
  5 s that is about 170,000 ids a day in each; keeping the newest few per pipeline would do.
- main has moved (Spark removed, `PipelineRunService.scala` is touched by both): merge before the final backend suite.
