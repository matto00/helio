## Skeptic Report — final gate (round 1, skeptic-final-2.md)

Reviewed commit: ca2aa14d9b5dcfb40e190b0c54ae54ccbe28f82d, against base 74798d572 (resolved live; V178 still free on `origin/main`).
Evidence folder (E): `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/skeptic2/`

The product behaves correctly in everything I checked. Two parts of it have no test that notices when they break, the first of them an owner decision on the
most common kind of Output. Both tests are written and proven; no product change is needed.

### What I verified (with evidence)

**Round 1's request is met.** `DashboardRunEventsOrderSpec` is in, publishes the run inside the read, and is named in `design.md` item 5. Its red run is `red-run/run8-*`; evaluation-5 repeated it.

**What round 1 did not look at, on the running app (HTTP/1.1, my own probe, every Output on a pipeline STEP)**

| 3 panels a pipeline, a run every 5 s | Requests in the first minute, opening included | Refused | Change on screen, median / slowest | Streams open at once |
|---|---|---|---|---|
| 1 pipeline, metric and chart in a story group | 29 | 0 | 3.4 / 4.6 s | 1 |
| 3 pipelines, one with a story group | 48 | 0 | 3.8 / 6.3 s | 1 |
| 10 pipelines | 95 and 94 | 0 | 9.5 / 14.1 s, then 3.8 / 4.7 s | 1 |

- The slow first run with 10 is not the page. In that run the server itself finished those pipelines' runs 10 to 15 s apart on average (up to 20.7 s, `pipeline_runs.completed_at`) instead of 5. The repeat had normal times.
- Story group looked at: number, sparkline, chart and the table beside it all show the newest value (`E/out/soak-3-story.png`). No console error in any of the four runs.
- **Old page (74798d572) with the new server:** works as today: changes appear, 131 requests and 13 refusals in the first minute with one pipeline (`measurements.md` "before": 126 and 14).
- **New page with the real previous backend:** cards still update, median 28 s, by the `runs/latest` fallback; no refusal.
- **Previous release beside V178:** the previous backend starts on the migrated database, runs its schedules and serves the pages.

**Tests, by deliberate faults (throwaway worktree, removed)**
- Page: 24 faults over 522 tests in the affected files. 14 were noticed by a test of the rule they break. 10 were not: 2 of these change nothing in practice (10, 16), the other 8 are in the notes.
- Backend: 6 faults, clean run 275 of 275. One changes nothing (a second guard covers it). The other **five all went unnoticed**: see the change requests. The four of CR1a, CR1c and CR2 also ran against 1,655 tests in 159 specs, all green.
  Every spec that names the version table, the mark, the size or the filter check was among them. List of faults: `E/out/faults.txt`.

**Read in full:** the backend part, V178, and the page's stream, record, gate, batch, opening and cache code. Leaks: places, slots, subscribers and timers are given back on every path I followed. The tests
do not prove all of them (CR2).

**Gate logs:** taken from `gate-run.sh list`: on 8292767bb all exit 0; on ca2aa14d9 the four light ones exit 0; the full backend suite's one failure is as reported. No full suite repeated.

### Verdict: REFUTE

### Change Requests
1. **D13 is not tested for Outputs on a step.** `raise`, `markOf` and `savedRowCounts` each have one SQL branch for steps and one for roots; the tests cover the root branch. Every Output behind a limit, filter or
   aggregate step uses the other one. With each of these faults the specs stay green:
   - `markOf`, step branch, finds nothing: the filter check is worked out once and never again, whatever a run writes.
   - `raise`, step branch, `DO NOTHING` instead of the update: the version never changes after the first write.
   - `savedRowCounts`, step branch, finds nothing: a sorted or filtered read of 50,000 rows costs 1 again, so the owner's limit on server load is gone.

   The first two break "The answer SHALL always be the one the current rows give" (`joint-run-reads/spec.md`). HEL-2258 will change rows in place on exactly these nodes, and `design.md` item 4 promises it tests that
   go red. For steps they don't: the backfill test only sees the first insert.
   Fix: add `E/out/NodeSnapshotStepVersionsSpec.scala.txt` (3 tests, as it is or as cases of `NodeSnapshotVersionsSpec`) and name it in `design.md`, "For HEL-2258", item 4.
2. **No test notices when a stream that cannot be opened keeps its place, or when the heartbeat is gone.**
   - `DashboardRunEventsRoutes.open`, `case Failure`: without `release()`, 20 failed openings (a short database outage) leave the account at 429 until the instance restarts. A 429 does not start the page's fallback, so its
     dashboards opened after that would not update by themselves. The joint read has this test ("give its place back ... when it cannot be weighed"); the stream does not.
   - `DashboardRunEventsStream`, `keepAlive`: without it the page drops and reopens every quiet stream after 40 s. The spec says the comment SHALL be sent.

   Fix: add `E/out/DashboardRunEventsOpeningSpec.scala.txt` (2 tests, no database).

Proof for both: 5 of 5 pass on this commit (`E/be/new-green.out`), 5 of 5 fail on the faults (`E/be/new-red-A.out`), and the `raise` fault alone fails 2 (`E/be/new-red-B.out`). Only these two specs and the light
checks need to run; no full suite.

### Non-blocking notes
- Page rules that no jest test guards: 7 faults together left 9,080 page tests green. The code is right in each case. Worth adding if the files are open anyway:
  - a character split over two chunks in `readLines` (names with accents would be garbled);
  - two refused batches holding the same read, in `waitAndRepeat` (the second asker would wait forever).
  - The others: `runRefresh` passed on in `PanelCard`, `StoryMemberBody` and `MobilePanelStack` (the card test does its own wiring; close to HEL-2273, so left out of the requests), and two session-reset lines.
  - Fault 13 (the snapshot's runs taken in the server's order) was also unnoticed; it was not in the run of 7.
- After a refused batch is sent again, a request that never gets any answer keeps runs that already wait at the gate until the next run arrives (the 10 s limit is not armed on that path). Only a dead connection does this.
- Not done by me: the load figures, "Updates delayed" on screen (round 1 looked at it in both themes, and no product code changed since), and a dead connection on the server.
- The Edit tool was not available. Faults were small patches in a throwaway worktree. Both worktrees, all servers and sbt are gone. The probe's test accounts are in the lane database, which is dropped at delivery.
