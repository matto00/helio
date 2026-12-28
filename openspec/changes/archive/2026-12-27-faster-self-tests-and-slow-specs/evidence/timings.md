# Timings

Local: wall seconds of `nice -n 19 npm run ...`, two runs each, nothing else heavy of this lane running (other lanes were;
each file records the load). CI median: the step's duration over 13 successful `main` runs of 2026-12-25 to 27
(`ci-step-times.txt`).

| Item | Before (s) | After (s) | CI median before (s) | Shown to still work |
| --- | --- | --- | --- | --- |
| Credential self-test | 357.3, 354.7 | 116.2, 100.9 | 496 | `red-cred-*.txt` (10 faults) |
| Dev-data self-test | 103.2, 103.1 | 15.4, 15.1 (114/114 pass) | 110 | `red-dev-data-no-clear.txt`, `stuck-psql-still-killed.txt` |
| sbt hang self-test | 41.9, 42.1 | same script; a PR that leaves its files alone does not run it | 45 | `red-needed-*.txt`, leg-guard selftest |
| Commit hook, code commit (`2fec94d69`) | 700.3 (one run, full hook) | unchanged by design | n/a | `hook-mixed-commit.txt`: every check ran, jest included |
| Commit hook, report-only commit | about the same as a code commit (the hook had no skip) | 2.9 (`934f17bba`; amended to add this line, same short path) | n/a | `precommit-scope.selftest.mjs`, `red-scope-*.txt`, `red-parity-real-hook.txt` |

The sbt self-test now runs in `backend-compile`, so `backend` legs start about 45 s later on a `main` run. In 12 of the
13 runs read, `e2e` ended after `backend`, as design D4 says; in run 52009742991 `backend` ended 2 s after `e2e`.
Those runs had 5 backend and 14 `e2e` legs; `main` has had 6 and 17 since, and no run on those counts was read.

Backend specs are in the table below, the removed migration classes (design D6) in their own section after it.

## Backend specs (tasks 2.1 to 2.5)

JUnit seconds per spec on this machine, two runs before any edit and two after (`backend-times.txt`), forked groups serial, other lanes busy
(each run's first line holds the load). CI seconds are the design's expectation, not measured here. Test names and counts are unchanged except
in WebhookIngestBounds (one test moved), DraftPreviewLimiterAuth (one renamed), DatabaseConnectionTimeout and TogetherCases (new).

| Spec | Before (s) | After (s) | Design before -> expected (CI) | Red on the deliberate fault |
| --- | --- | --- | --- | --- |
| DraftPreviewHeap | 84.4, 84.4 | 31.3, 31.6 | 232 -> 95 | `MaxLiveCells` x2: 111.2 MB over 96 (f1a) |
| RestReadDeadline | 68.4, 68.4 | 15.5, 15.5 | 69 -> 16 | `PinnedExchange` +10 s: 18 of 28 (f1a); with the two body `toStrict` limits too: 28 of 28 (f2c) |
| SqlConnectDeadlineStall | 66.7, 66.7 | 14.3, 14.3 | 67 -> 15 | `SqlConnectDeadline:41` +5 s: 57 of 57 (f1a) |
| GuardedObjectFetchDeadline | 33.2, 33.2 | 8.8, 8.9 | 34 -> 9 | `:96` +3 s (f1a); with `:58` too, 9 of the 10 waiting cases (f2c); the tenth on its own message (f4) |
| RequestCpu, 9 specs | 68.3, 63.2 | 34.6, 34.8 | 145 -> 75 | stray hashed set in `RequestNameLimits` and `PivotStep`, `InsightContextBuilder:189`: 12 tests, R1, P1, P6 included (f2a) |
| DefaultReadHeap | 11.7, 11.6 | 2.6, 2.5 | 46 -> 8 | `BytesPerValue` 90: 394 MB over 384 (f2b) |
| BigQueryReadHeap | 7.4, 7.2 | 4.8, 4.8 | 23 -> ? | nested fields dropped: (1, 1) not (1, 301) (f2b); `HeapMargin` 1.0: margin spec (f3) |
| OutputHistoryCostMeasurement | 2.5, 2.4 | 1.0, 1.0 | 4.5 -> 2 | fixture without history: 1031 not greater than 1031 (f3) |
| WebhookAutoRunPileup | 37.3, 37.2 | 21.3, 22.7 | 74 -> 40 | retry time not spaced: 3 of 3 (f2b) |
| WideSchemaStepClaim | 21.4, 21.4 | 11.7, 11.8 | 23 -> 12 | claim from a private pool: both waits answer 200 (f3) |
| SourceRowsSampleBusy | 20.8, 20.8 | 10.9, 11.0 | 22 -> 12 | request wait 22 s: 2 of 2 (f1b) |
| WebhookIngestCapacity | 27.2, 27.3 | 17.5, 17.4 | 30 -> 20 | preview on its own pool: 200 not 503 (f3); read deadline 16 s: not under 15 s (f2b) |
| WebhookIngestBounds (408 test moved) | 17.3, 17.2 | 7.5, 8.4 | 10 -> 0 | see the Capacity row (f2b) |
| OutputHistoryBatchedThin (edit reverted) | 23.5, 24.0 | 24.4 (the file is as before) | 44 -> ~25 | not needed: unchanged from `ab6773942`. The edit measured 20.2, 22.0, about 3 s on a data-loss test, so it was dropped; the f2b block in `red-backend.txt` and `fault-backend.diff` belongs to the dropped edit |
| AutoRunTwoInstanceDeadline | 36.3, 36.3 | 9.4, 9.5 | 38 -> 8 | `releaseClaim` deletes nothing: 2 of 2 (f3) |
| DraftPreviewLimiterAuth | 7.9, 8.5 | 2.2, 2.3 | 17 -> 4 | `DraftPreviewRoutes:144` limit +1: 200 not 429 (f2b). The design's `ApiRoutesCoreWiring:195` stays GREEN (f1b): the route passes its own limit |
| RestRowShapeCorners | 9.5, 9.5 | 4.4, 5.3 | 22 -> 15 | 15 ms per row: 11955 ms on the run and its repeat (f2c); a `ListMap` (f1b) stays green under the 10 s guard |
| DatabaseConnectionTimeout | 10.0, 10.0 | 0.01, 0.02 | n/a | `application.conf:115` deleted (f1b), `:161` deleted (f3): 30000 not 5000 |
| TogetherCases (new, the helper's spec) | n/a | 3.8 | n/a | its probe suite holds one failing and one never-ending case; exactly those two fail |

Sum of the listed specs, first run of each: 554 s before, about 226 s after (helper spec included, BatchedThin at its old form). Overlap: 5 of 5 green runs beside a second busy
JVM (`overlap-backend.txt`). Red runs: `red-backend.txt` (f1a to f4); the faults as applied: `fault-backend.diff` (all reverted).

DraftPreviewHeap peaks (MB), one run per shape against the old maxima of three (`heap-new-single-run.txt`, `heap-old-three-runs.txt`): chain
70.8 / 71.0, comb 53.5 / 53.8, lane-held 55.9 / 55.9, select-held 74.5 / 74.6, fresh-chain 60.0 / 60.1, doubling-5 31.3 / 31.5, doubling-6
31.4 / 31.3, the four fan-outs 2.5 / 2.5, extra-ids 41.3 / 41.2.

## Finished migrations (design D6, task group 3)

| Item | Before (s) | After (s) | Tests before -> after | Shown to still work |
| --- | --- | --- | --- | --- |
| 16 migration classes | 25.2, 23.5 (`backend-times.txt`, before-D; JUnit, without `beforeAll`) | removed | 61 -> 0 | `removed-classes.md` |
| Moved checks, added to 4 existing specs (the fifth extends a test) | n/a | 0.08, 0.09 together, no new database (`after-d6-moved-times.txt`) | 0 -> 4 new tests, 1 extended | `red-d6.txt` |

Weight of the removed suites in the committed CI weights (JUnit time plus setup): 59.8 s of about 5,000 s; heaviest
backend leg 1000 -> 988 s of weight on the five legs and weights of that time. After merging `main` (six legs, new
weights, unknown suite at the 75th percentile) the heaviest leg is 914 s of weight, 903 s without the removed suites
(62.9 s of rows), which at the same runner ratios is a 501 s step on the median runner and 614 s on the slowest seen,
under the 840 s limit (`shard-headroom.txt`). No regeneration is asked for: times only go down.
