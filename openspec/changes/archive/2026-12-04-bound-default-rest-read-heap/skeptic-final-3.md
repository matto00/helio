## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `ad46a04feac6f785da5deaf70ffeb426b1e436cc` on `bug/bound-default-rest-read-heap/HEL-1961`. The live review base `resolve-review-base.sh` returned is `1cb6090c421e7accbe2e692c56da0d83cb1fe464`, and `origin/main` is an ancestor of HEAD. The worktree was clean before my run. Afterwards the only untracked file is my mutation evidence, `evidence/red-sk3-deadline-body-released-mid-read.txt`.

### What I verified (with evidence)

**1. The round-2 fix (ad46a04fe) is deterministic.**
- The diff touches tests only: `DefaultReadDriverSpec.scala` (+5/-1) and `DefaultReadStub.scala`. No `src/main` file changed. `driverOf` gains an optional `clock`, which it passes through the existing production seam `retryTiming = Some(RestRetryTiming.live(..).copy(nowMillis = c))`. The deadline timer stays real, because `startTimer` is `None` and `system.scheduler.scheduleOnce(totalTimeout, ..)` is used.
- I traced the timing in `RestPagedFetch.scala` from line 45 to line 71:
  - The first clock read sets `deadlineAt = 0 + 1000`. Every later read returns -29000.
  - That makes `timeLeft` 30000 ms and `bodyTimeout = min(30 s, 30 s)`. Page two's `toStrict` therefore cannot time out for 30 s, while the real deadline timer fires at 1 s.
  - `overdue` (`-29000 >= 1000`) stays false until `hit` is set by the timer.
  - The race that round 2 saw (body timeout equal to the paging time left, about 1 s) is structurally gone.
- What if some other component read the clock before `fetch`? Then `deadlineAt` would come out negative. The fetch would end at once with the budget error and issue no page-two request. `p.body.inUse should be > 0L` would then fail. So a wrong clock order fails loudly; it cannot produce a vacuous pass.
- I ran the whole `com.helio.domain.connectors.*` package 3 times at HEAD (`sk3-connectors-{1,2,3}.log`). Each run finished 46 suites and 883 tests with 0 failed, in 66 to 68 s. The named test passed in every run.
- The executor's `cycle3-race-run{1,2,3}.log` show the same result: 883/0 three times.

**2. The test still guards what its title claims; it is not vacuous.**
- I ran my own mutation with the driver's `mutate.sh`: `RestRequestIssuer.scala`, `hold.foreach(_.shrinkBody(response.entity.contentLengthOption))` replaced by `hold.foreach(_.releaseAll())`, running `testOnly DefaultReadDriverSpec`.
- Result: 12 succeeded, 2 failed. One failure is the target test at `DefaultReadDriverSpec.scala:161`, `0 was not greater than 0`, which is the `p.body.inUse should be > 0L` mid-read assertion after the deadline. The other is the chunked-body test at line 67.
- `mutate.sh` restored the file, and `git status` shows only the new evidence file.
- Evidence: `openspec/changes/bound-default-rest-read-heap/evidence/red-sk3-deadline-body-released-mid-read.txt`. It matches the executor's `red-deadline-body-released-mid-read.txt`, whose line numbers (161) belong to the post-fix file, so that evidence came from the new version.
- The "free it when the body ends" half is still asserted: after `block(..).success(())`, the test checks `eventually(body == 0 && slots == 0 && parse == 0)`.

**3. Round-2 verified items vs. the new diff.**
- The new diff is test-only, so round 2's production findings are untouched: the CR1 scan key count and the CR2 parse reservation held through extraction (`reads.extracting` in `RestPagedFetch`).
- The only file both the main merge and this change touch is `backend/project/test-suite-weights.tsv`. The shard partition check ran in every shard without error, and every shard exited 0.

**4. Full backend `sbt testFull` at HEAD is green.**
- Setup: `HELIO_TEST_SHARD_COUNT=10`, `nice -n 19 sbt -J-Xmx3g`, `DATABASE_URL=..helio_hel1961`, `DB_USER=$USER`, one JVM at a time, each shard under a 585 s internal timeout.
- Logs: `/home/matt/Development/helio/.concertino/scratch/HEL-1961/sk3-shard{0..9}.log`.

| Shard | Exit | Secs | Suites | Succeeded | Failed | Canceled |
|---|---|---|---|---|---|---|
| 0 | 0 | 119 | 46 | 432 | 0 | 0 |
| 1 | 0 | 145 | 98 | 980 | 0 | 0 |
| 2 | 0 | 161 | 103 | 1919 | 0 | 1 |
| 3 | 0 | 162 | 103 | 1159 | 0 | 0 |
| 4 | 0 | 154 | 104 | 1386 | 0 | 4 |
| 5 | 0 | 170 | 104 | 987 | 0 | 0 |
| 6 | 0 | 201 | 104 | 1319 | 0 | 0 |
| 7 | 0 | 199 | 104 | 1280 | 0 | 0 |
| 8 | 0 | 164 | 104 | 1211 | 0 | 0 |
| 9 | 0 | 161 | 105 | 1138 | 0 | 0 |
| **Total** | | | **975** | **11,811** | **0** | **5** |

- Every shard printed `[hel1468-guard] ScalaTest summary: failed=0 aborted=0 unreadable=0`.
- The 5 cancels are measurement-only cases: `HELIO_MEASURE=1` report-only cases, the `OutputFilteredMetricMeasurementSpec` 500 ms case, and the draft-preview 192 MB heap case. That is the same count of 5 the evaluator recorded.
- No known flake fired, and no shard hit the time limit; the slowest took 201 s.
- `RowCapRunSpec` ran in shard 7, and all its tests passed. That includes "should be held from before the first page request until the rows exist, one permit per read (R6/M11 order)" and the R6 busy-refusal case.

### Verdict: CONFIRM

The narrow round-2 defect is fixed deterministically and without weakening the test: the mutation turns it red at the exact assertion its title names. The full post-merge backend suite is green across all 10 shards. Running the connectors package 3 more times reproduced no race.

### Non-blocking notes
- The lagging clock relies on `RestPagedFetch.fetch` being the first caller of `nowMillis` for this read. If that ordering ever changes, the test fails loudly instead of passing vacuously, so no action is needed. A one-line comment saying so would help a future reader.
