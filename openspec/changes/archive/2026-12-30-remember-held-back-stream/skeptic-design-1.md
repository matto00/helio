## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `7e0506f5b87f5d2d81da14a78c43741ba17e23ec` (planning files uncommitted). No earlier design reports (`READY count=0`).
Code reading only: no servers, suites or browser.

### What I verified (with evidence)

- **D1, the button.** `DashboardRefreshLine.tsx`: `UpdatesDelayedNotice` is a sibling before `RefreshButton` only in the owner's reserved form, so
  the button moves from child 2 to child 1 when the text arrives and React replaces it. One key in all forms fixes that. The CI snapshots
  (`evidence/ci/hel1738-line-snapshots.txt`, call@4628) show the reserved form before the call and the filled form after it, so the
  hel1738 failure is explained by the same swap, not guessed.
- **D2 to D4, the memory.** `runEventStream.ts` keeps `attempt` and `failing` on each `Connection`, and `apply()` makes new ones per set: the cause of the
  repeated wait is as stated. I walked the rule through each case the ticket and brief name: one failure, quick failures (restart), offline, sleep (over 60 s
  by the clock), 401, 429, 404/405 (old server) all leave the memory unset. Accepting any whole first message clears it, and `online` and the 30 s wait give a way back.
  Moving on early still teaches (10 s or more). `closeEntry` really does stop the fallback at zero entries while `watch()`/`apply()` return early for the same key,
  so D3's "leave and return" point is real and covered (task 5.1).
- **D5, the server.** `latestFinishedInternalBatch` (`PipelineRunReadOps.scala:179`) picks the newest succeeded and the newest finished run by `completed_at`, ignoring runs in progress.
  It bypasses access rules, and the plan calls it only after `findByIdShared` in `PipelineRunQueries.latestRun`. The stream already gives the same runs to the
  same callers. `helio-mcp` does not use `runs/latest` (no match). The field is added, the old ones stay; both deploy orders work.
- **D6, the page.** `applySnapshot` treats any unknown run on a known pipeline as news, so a success behind a failed, dry, running or overlapping run is announced. An empty `finishedRuns`
  marks the pipeline as answered, so its next run is news. With `ageMs < watchedFor + 30 s` the late first look keeps working (today's `late`).
- **D7, the repeat.** `announcedBy(runId) === "record"` followed by `handleLiveRun` tells once more, marks it `event`, and so never a third time; the baseline is not moved back.
- **D8, hel2269.** `evidence/ci/t2269.txt`: the last run ended at 28.9 s, 15 cards were already right, the 16th waited from 29.28 s, the limit struck at 30.0 s, and the last four showed by 30.7 s.
  The test ran out of time; no run was late. The limit is not raised.
- **Specs.** The weakened sentence in `panel-run-refresh` is replaced by the full guarantee; both MODIFIED requirements repeat every existing scenario.
- **"Done when" items, comments included:** each has a task (1.1 to 1.3, 2.1 to 2.4, 3.1 to 3.5, 5.1 to 5.3), with a red run first.

### Stated selection criterion

"none stated" as an overall criterion. Per decision, the reasons given are: "a restart or a break causes that in 3 s. A false memory is cheap: a few extra `runs/latest` reads until the
next stream gets through" (D2, against learning from the existing three failures), and "so a success behind a failed, dry, running or overlapping run is found" (D6).

### Verdict: CONFIRM

### Non-blocking notes

1. **Over 100 pipelines (several connections).** (a) D3 "marks the current connections `failing`" must skip accepted ones: only `accept` clears `failing`, so a
   working connection would keep the fallback on until its renewal at about 240 s. (b) Connections opened together can add up to three held openings in one 25 s break. Count such a round once.
2. **The clock.** Judge the 10 s and 60 s with `Date.now()`, not `performance.now()`, which may stand still during sleep. Judge each opening once: a connection closed while waiting to retry
   has no opening, and `close()` also makes the pending read reject. In `reset()` forget the count after closing, not before.
3. **The table.** The ticket asks to repeat HEL-2276's table for the second dashboard. That table used runs at 5, 40, 75 and 100 s and also 30 pipelines for rows 0, 4 and 5; the plan has 1 and
   40 s and one pipeline. Add 75 s (or 100 s) and those 30-pipeline rows, or say in `measurements.md` why they were left out. Rows 7 and 8 change with time. In row 8 the page has
   probably not learned yet when the second dashboard opens at 120 s (about one held opening), so a wait there is expected: explain it, or open the dashboard later as well.
4. **Risk text.** "A proxy that fails quickly is not remembered; at most about 33 s" leaves out slow answers other than `504` (a 502, 408 or an HTML page after 20 s): they reset the count, so there
   the wait of about 65 to 78 s returns on each dashboard. Leaving 503 out is right (the server's own overload or timeout). State the limit.
5. **D8.** The run limit is 10 a minute and `clearRunRateWindow` empties it every 10 runs. With 4 at a time, wait for each group of at most 10 to end before emptying it, or a run may get 429.
6. The 30 s first-sight margin of the fallback is in the design but in no spec sentence; the `pipeline-run-sse` one says 3 s for the stream. One clause would do.
7. Update the "Known gap" wording and header comments (`LatestRunResponse`'s comment, `reconcile`'s) with the change.
