## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `8ff38850c45292e34a1618f7c5ea28b7e7368ae5` against `7e0506f5b`. My own probes are in the main checkout under
`.concertino/runs/HEL-2333/evidence/evaluation/`.

### Phase 1: Spec Review — PASS
Behaviour matches the ticket, its comments, the design and the four spec deltas. No scope creep. Checked:

- **The rule** (`streamHeldMemory.ts`): only `silent` or `closed` endings of 10 to 60 s while online count. A `429` and an early close leave the count alone;
  any other answer, a quick loss and a slept-through opening set it to 0. Count and memory are page-level, forgotten at `reset()`, and nothing is stored.
  My probes (`eval-probe.txt`, 5 of 5): 60 s of lost connections on a working page teach nothing; one held opening then a working one sends no
  `runs/latest`; a stream that works again is tried while dashboards are switched every 12 s; a session reset with cards mounted starts anew;
  a success told from a read is told once more by its late event.
- **A working stream sends the same requests:** my own five-minute run gave 17 requests, route by route the same as the recorded "before" (`smoke.jsonl`), and none for `online`.
- **Behind proxies, own cells:** never answered + run in progress, second dashboard 31.6 s, back 2.7 s; a byte every 10 s + overlap, second 32.0 s; headers only + dry run, first 76.0 s;
  nothing held 1.1 s. They agree with `measurements.md`.
- **One repeat:** `applyReadRuns` tells again only a run told from the record; the telling marks it `event`, so there is no third.
- **Access:** `finishedRuns` is read only after the unchanged `findByIdShared`; no access, unknown and never run stay `404`. The spec compares the stranger's body with the unknown pipeline's.
- **Mixed versions:** the old fields stay (old page). A missing `finishedRuns` takes the old path (new page), covered by a test.
- **Changed tests are justified:** `held.test` follows the new 30 s cadence (8 to 6 openings) and the one repeat; `snapshot.test` now stands for an older server.
- 5.6 (one full backend suite) is still open and is the orchestrator's, after merging main.

### Phase 2: Code Review — FAIL
Issues:

1. **The 10-second limit, on which "one failed connection or a short network break does not switch a working page" rests, is not guarded by any test.** With `waited >= HELD_AT_LEAST_MS` removed from
   `streamHeldMemory.ts:42`, all 154 fan-out tests stay green (`mut-all-noLower.txt`; the harness passes unmutated and turns red for the online, sleep, round and 429 mutations). The case named "three
   quick failures, as a server restart gives" answers `502`, which resets the count whatever the limit is. A lost or refused connection (fetch rejects, or the stream drops) is the usual form of a break or restart, and no test has it.
   The code is right today; the guard is missing on an explicit "done when" item. Likewise, removing the "closed within 10 s leaves the count alone" clause (line 41) keeps all tests green (`mut-all-noClosedShort.txt`).

Everything else is clean. Gates, all on this commit, `REUSED`, logs read (`gate-logs/`): lint 0; format 0; jest 1448 root + 14621 frontend passed; build 0.
Backend: 16993 passed, 2 failed, both in `WideRowRunSameHashSpec`.

**The backend failure is not this diff's.** Both failures are processor-time ratios (0.55 against 0.50; 0.95 against 0.80) over a pivot run and `OutputRowReads`. The diff touches neither: its backend code is the latest-run
answer, one JSON format and `ageMs`. The control with ordinary names failed too, and its fastest request took 760 ms against 250 ms alone, which is load. Alone the spec passes 3 of 3 (`gates/widerow-alone.log`). `origin/main` rewrites its R2 part.
No green full suite exists for this code yet, so the planned run on the merged code is required.

### Phase 3: UI Review — PASS
Running app at 375 px, light and dark (`phone.txt`, `phone-*.png`): the button is the same element, still focused, at the same position after the text arrives; Enter gives one click and one read, a tap one read. No
console errors. 1440, 1100 and 768: no horizontal overflow; no button at 1440 and 1100, as before. Servers used the lane database and are stopped.

### Overall: FAIL

### Change Requests
1. `frontend/src/features/panels/services/pipelineRunFanout.heldBack.test.ts`, "what does not teach the page" (tests only, no product change):
   a. Add a case where a working page's stream drops and at least three reopenings are lost quickly (the fetch rejects, for example after 300 ms), and the next dashboard then starts with its stream and no `runs/latest`.
      `runStreamMock.ts` needs a way to reject a pending opening. It must be red with `waited >= HELD_AT_LEAST_MS` removed.
   b. Add a case with two held openings, then a dashboard left within 10 s, then one more held opening: the page remembers. It must be red with the `closed` clause of `streamHeldMemory.ts:41` removed.
   Save both mutation runs with the others in `evidence/mutations/`.

### Non-blocking Suggestions
- `measurements.md` states a gap that stays: rows stored more than 2 s late while the stream is down when the event is published leave the cards old until the next run or a reload. It predates this change and is narrow; tell the owner.
- `streamHeldMemory.ts` `waitMs()`: if the computer's clock is set back while remembered, the next try is put off by that much. `Math.min(..., 36_000)` would bound it.
- The viewer case in `DashboardRefreshLine.refreshButton.test.tsx` passes without the key (`button-red.txt`: 1 failed, 9 passed). It is a guard, not a proof; say so in its comment.
- `pipeline-run-sse` names the 3 s margin; the 30 s first-look margin without a stream is in no spec sentence.
