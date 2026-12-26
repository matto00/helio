## Source

- `frontend/src/features/panels/services/pipelineRunFanout.ts` — `connect()` compares with `runs/latest` once the stream is accepted, beside the stream and aborted with it (D3); reads first only when there is nothing to compare with; reopens 500 ms after a terminal event (D6, `scheduleConnect()`, shared with the retry). Outdated comments corrected.
- `frontend/src/features/panels/services/pipelineRunRecord.ts` — new: comparison with the record, the single `announce`, the announced rule for live events, and the 2 s pending run.
- `frontend/src/features/panels/services/pipelineRunMemory.ts` — new: page-level run memory (observed ids, answered pipelines, announced runs) and its session reset.
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` — `TERMINAL_STATUSES` moved to `pipelineRunRecord.ts`.

## Tests

- `frontend/src/features/panels/test/runServerMock.ts` — new: a mock of both endpoints whose order the test controls (accept, refuse, push, close, drop, held `runs/latest` bodies).
- `frontend/src/features/panels/services/pipelineRunFanout.streamGap.test.ts` — new: the first red probes (G1 and the adopted run's later event).
- `frontend/src/features/panels/services/pipelineRunFanout.compare.test.ts` — new: guards, D5 and D6.
- `frontend/src/features/panels/services/pipelineRunFanout.besideStream.test.ts` — new: D3, including the orders the old sequence ruled out.
- `frontend/src/features/panels/services/pipelineRunFanout.test.ts`, `frontend/src/features/panels/services/pipelineRunFanout.scopedRefetch.test.ts`, `frontend/src/features/panels/services/pipelineRunFanout.origin.test.ts`, `frontend/src/features/panels/services/pipelineRunFanout.remount.test.ts` — changed; reasons below.
- `e2e/hel2269-run-while-stream-opens.spec.ts` — new: a held stream on a first connect and a return, and six pipelines on one dashboard over HTTP/1.1 (73 requests in the window, target 90, counted by `apiRequestCounter`; red on `ea4e29f50`'s fan-out, `red-run/run4-six-ea4e29f50.txt`).

## Changed mocks and request counts (C2: no notification count changed)

- `pipelineRunFanout.test.ts` — 1.1, 1.2, 1.3 (both) and 3.1: fetch counts 2 to 3, and 4 to 5 for the reconnect, because a first connect reads `runs/latest` twice. 3.1 also asserts one stream, which the old count of 2 stood for. 1.3 moves the clock 500 ms for the reconnect (D6).
- `pipelineRunFanout.scopedRefetch.test.ts` — counts 4 to 6 (two pipelines), 4 to 5, 2 to 3 (the extra read). `latestRuns` fixtures gained one entry each (plain load, queued, reconnect gap, redundant id, failed reconnect). Fake timers in "fails rather than succeeds", reconnect gap, redundant id, failed reconnect and the terminal test: the 500 ms (D6), and for the reconnect gap the 2 s wait, with "not told before" asserted.
- `pipelineRunFanout.origin.test.ts` — the URL list has the second `runs/latest` read.
- `pipelineRunFanout.remount.test.ts` — the `run-events` mock is accepted instead of pending for ever (the comparison only happens once it is); fixtures gained the extra read; the resubscribe test uses fake timers for the 2 s wait and asserts "not told before 2 s".

## Mutations

Each turned a named test red and was reverted: old order, swap only, "answered" only for terminal runs, first observation by "answered" alone, "answered" per entry, live path on the last observed id, comparison ignoring announced runs, second read on reconnect, announce from the record at once, drop the late event, no timer, timer not cleared on close, observed while pending; comparison not aborted with its stream, not aborted on the last unsubscribe, aborted answer applied, comparison awaited again; no reopen delay, reopen timer not cleared.

## Run evidence (`red-run/`)

- Red on unmodified code: `red-jest-g1-d2.txt`, `red-e2e.txt`, `red-e2e-2.txt` (the final first-connect and return tests against the old fan-out). D3 red on `ea4e29f50`: `red-jest-d3.txt`. The red jest test of the first run was kept out of its commit (the hook runs jest).
- Before the change: `base-*.txt`. Final code: `run4-*.txt` (large run 9 of 9 on the new rows, `hel1575` 80 of 80, `hel1094`, `hel1643`, `hel1392`, `hel1774` counts within target, the new spec 15 of 15). Other `after-*`, `d3-*` and `d6-*` files are intermediate states.
- Large run against the old fan-out: `before-large.txt`, old rows 3 of 3.

## Stated limit: many pipelines on one dashboard over HTTP/1.1

New rows within 20 s of their run, before and after: 5 pipelines 5 of 5 and 5 of 5; 6 pipelines 6 of 6 and 6 of 6; 7 pipelines 3 of 7 and 0 of 7 (both end at 6 of 7, the rows one run late). Accepted by the orchestrator; see design.md D6. Not measured over HTTP/2.

## Evaluation 1 findings

- `pipelineRunRecord.ts` — the pending timer announces its run but leaves the observed id if a newer run moved it during the wait. `pipelineRunFanout.compare.test.ts` "a newer failed run announced during the wait stays the baseline" (red first: `red-run/red-jest-baseline-back.txt`; removing the condition turns it red again).
- `pipelineRunRecord.ts` — a run told again by its own late event likewise leaves the observed id if a newer run was recorded since. Test "a late event after a newer run is told again, and the newer run stays the baseline" (red first: `red-run/red-jest-late-event-back.txt`; mutation turns it red).
- `design.md` Risks — the wider window of the "newest by start time" case, for HEL-2273.
- `docs/live-draft-preview.md` §13 — the note about the fan-out's header comment now says it was corrected.

## Request budget of `hel1566-chart-entrance` (test only)

CI refused its last reload with a `429` (126 `/api` requests in 60 s, limit 120). Counted with `apiRequestCounter`, seeding included (`red-run/hel1566-count-*.txt`): 143 on main's fan-out, 149 on this branch (in the dev build a reload now requests each stream twice under StrictMode and reads `runs/latest` once less, net +6 over five loads).

- `e2e/hel1566-chart-entrance.spec.ts` — resets the user's rate window before the second load and asserts each side of it: 72 before, 77 after (target 90). Timeouts and entrance assertions unchanged, still five loads. On a backend without the reset route the helper waits 62 s, within the test's 240 s (from `rateWindowReset.ts`, not run here).
- Run 5 of 5 (`red-run/hel1566-after.txt`). Mounting a bar chart before its width is known (`ChartPanel.tsx`, temporary) turns it red (`red-run/hel1566-mutation.txt`).

## Task 1.6, `usePipelineRunEvents` (not changed)

Same shape on a first connect: it reads no record (`red-run/probe-editor.txt`), so a run that ends before the stream is accepted leaves its status `null`. The editor opens that stream only for a run the page itself posts, and the POST's own result refreshes previews and run history and closes the stream (`usePipelineRunAndSaveActions.ts`, `usePipelineRunStream.ts`, read, not run), so nothing stays stale.
