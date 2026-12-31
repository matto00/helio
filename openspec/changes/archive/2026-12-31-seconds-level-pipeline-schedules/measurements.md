# HEL-2258 planning measurements (main b77e9a699, no product code changed, 2026-12-28)

Setup: one backend, lane database, desktop. Tick forced to 1 s and the run budget lifted by environment for this process only.
Sources are stored datasets, so no provider wait is included. 3 table Outputs per pipeline, 2 steps, 60 to 90 s per case.
Raw: measurements.jsonl, browser.jsonl. Scripts: measure.mjs, browser-probe.mjs. The first "one-10s" line is invalid: the
probe's own writes armed dataset auto-runs. Later cases change the stored rows directly.

| Case | gap between runs p50 | source change to readable, max | WAL written | Postgres CPU, one core | tx/s |
|---|---|---|---|---|---|
| no schedule, 1 s tick | - | - | 0.4 KB/s | 0.2 % | 19 |
| 1 at 5 s, 100 rows | 5.16 s | 4.5 s (n=12) | 18 KB/s | 0.3 % | 28 |
| 1 at 10 s, 100 rows | 10.30 s | 9.0 s (n=8) | 10 KB/s | 0.3 % | 23 |
| 5 at 5 s, 100 rows | 5.17 s | 4.4 s | 95 KB/s | 0.9 % | 61 |
| 10 at 5 s, 100 rows | 5.18 s | 4.6 s | 173 KB/s | 1.6 % | 103 |
| 30 at 5 s, 100 rows | 5.22 s | 4.7 s | 579 KB/s | 4.0 % | 267 |
| 10 at 5 s, 500 rows | 5.20 s | 4.6 s | 829 KB/s | 2.6 % | 102 |
| 10 at 5 s, 1,000 rows (added later) | 5.36 s | 3.9 s (n=9) | 1,484 KB/s | 4.0 % | 95 |
| 1 at 5 s, 1,000 rows | 5.20 s | 5.0 s | 171 KB/s | 0.5 % | 28 |
| 1 at 5 s, 5,000 rows | 5.43 s | 4.7 s | 803 KB/s | 1.3 % | 27 |
| 1 at 5 s, 10,000 rows | 5.68 s | 4.9 s | 1,500 KB/s | 2.2 % | 27 |



Backend memory (RSS) peaked between 828 and 983 MB, and at 1,131 MB in the 10 x 1,000-row case, in every case, with no clear growth by load. Median run time 8 to 91 ms.

Browser, 1280 px, owner's open dashboard, source change to the number on screen:
| Dashboard | max | requests a minute | refused (429) |
|---|---|---|---|
| 1 pipeline at 5 s, 3 panels | 4.8 s (n=13) | 105 | 0 |
| 3 pipelines at 5 s, 9 panels | 2 of 6 changes never appeared within 30 s | 120 | 49 in the window |
| 1 pipeline at 10 s, 3 panels | 9.2 s (n=7) | 52 | 0 |
The account limit is 120 requests a minute. Each run costs 2 requests per panel plus 3 per pipeline.

Not measured then: two backends together, a real provider's delay, the production-size database (HEL-1435's small-database proxy
was about 5 times slower than this desktop), production's schedules.

# The finished code, two backends (task 4.13, 2026-12-29)

Setup: two backend JVMs from one compile on one lane database, default limits and the default 30 s tick, one owner-tier account
with 10 pipelines at 5 s (the account limit). Stored-dataset sources, 2 steps and 3 table Outputs per pipeline, as above. Each
pipeline's run-events stream was held open, half on each backend. 70 s per watched case, after 40 s of warm-up. Claims were
counted by a temporary trigger on the schedule row (an unlogged table, dropped after each case). Desktop, one run of each case.
Raw: `two/measurements-two.jsonl`, script `two/measure2.mjs` (lane scratch).

| | 100 rows | 1,000 rows | 10 at 5 s on main, 100 / 1,000 rows (above) |
|---|---|---|---|
| runs a second (backend A / B claims of the total) | 1.98 (122 / 20 of 142) | 1.94 (65 / 76 of 141) | - |
| due times claimed twice; due times skipped | 0; 0 | 0; 0 | - |
| gap between runs of one pipeline, p50 / p95 / max | 5.000 / 5.017 / 5.058 s | 5.000 / 5.025 / 5.038 s | p50 5.18 / 5.36 s |
| start after due, p50 / max | 0.02 / 0.08 s | 0.02 / 0.07 s | - |
| source change to `succeeded`, p50 / max | 3.3 / 4.0 s (n=14) | 2.3 / 3.5 s (n=14) | to readable, max 4.6 / 3.9 s |
| database log written (both backends' connections) | 175 KB/s (15 GB a day) | 1,626 KB/s (140 GB a day) | 173 / 1,484 KB/s |
| Postgres CPU, one core | 1.5 % | 3.8 % | 1.6 / 4.0 % |
| transactions a second | 105 | 103 | 103 / 95 |
| backend memory peak, A / B | 921 / 824 MB | 1,017 / 828 MB | 858 / 1,131 MB, one backend |
| most runs of the account executing at once, per backend | 2 | 2 | - |

All runs succeeded (run time p50 5 and 11 ms). No audit entry per run, no payload history. Run rows are 357 bytes and stop at 50
live runs per pipeline (seen: 500 rows for 10 pipelines after 8 minutes). Each Output keeps one history point per run, 690 to
846 bytes with indexes: 17,280 points and 12 to 15 MB a day at 5 s, before the hourly thinning.

**Three at once per owner per backend.** With runs this short the limit is not reached in steady state (2 at once). It was
reached when the 10 idle schedules woke together on a stream opening: 3 on each backend, 6 across both.

**Unwatched** (same setup, 100 rows, no stream held):

| | first minutes | after 5 minutes unwatched |
|---|---|---|
| gap between runs of one pipeline | 5.00 s | 60.0 s |
| runs a second | 1.98 | 0.16 |
| database log | 170 KB/s | 22 KB/s (about 1.9 GB a day) |
| Postgres CPU, one core | 1.4 % | 0.1 % |
| transactions a second | 94 | 9 |

Every pipeline dropped to once a minute at 300 to 301 s after the schedule was saved. When the streams were opened again the next
run started within 0.24 s (p50 0.15 s) and the 5 s period resumed with no due time claimed twice.

Still not measured then: the change on screen (task 4.14, below), a real provider's delay, a production-size database, and
production's schedules. The log figures of this section are from before the write of changed rows only (D14).

# Ten schedules with one slow run (task 5.5, 2026-12-30)

One backend, 10 pipelines at 5 s, 100 rows; one pipeline's version row locked for 6.5 s from just before its due time, four
times. Gaps between run starts, after 40 s of warm-up, about 90 s measured. Load average of the desktop 16 to 21 (other work).
Raw: `sched/sched.jsonl`, script `sched/sched.mjs` (lane scratch).

| | other nine: n, p50, p95, max, over 5.5 s | held pipeline: p50, max |
|---|---|---|
| main `3cdbbe15c`, tick 1 s, run limits raised | 204, 5.23, 6.84, 10.94 s, 36 | 5.22, 6.85 s |
| finished code, default tick and limits | 226, 5.00, 5.07, 5.11 s, 0 | 5.00, 5.98 s |
| finished code, two more busy processes | 226, 5.00, 5.03, 5.07 s, 0 | 5.00, 5.96 s |

# The database log with changed rows only (task 5.6, 2026-12-30)

One backend, the finished code, 10 pipelines at 5 s (stored datasets, filter and sort steps, 3 table Outputs), 30 s warm-up,
then 2 minutes (10 minutes where said), read a minute at a time with `pg_walinspect`, this database's records only, the probe's
own source writes left out (their TOAST too). `all`: every viewer count moves every 4 s, so the order moves. `some`: the title
of about 5 % of rows. Postgres CPU is the processor time of this database's connections (autovacuum workers not included).
Raw: `sched/split.jsonl`, script `sched/split.mjs` (lane scratch). `before` is the planning probe on the delete and insert write.

| rows | change | KB/s of log (before) | of which saved rows | GB a day | Postgres CPU, one core |
|---|---|---|---|---|---|
| 100 | all | 60.3 (187) | 46.6 | 5.0 | 1.7 % |
| 100 | some | 21.1 | 6.6 | 1.7 | 1.6 % |
| 100 | none | 9.6 (174) | 0 | 0.8 | 1.3 % |
| 1,000 | all | 576 (1,745) | 562 | 47.5 | 3.7 % |
| 1,000 | some | 49.1 | 38 | 4.0 | 3.5 % |
| 1,000 | none | 10.5 (1,659) | 0 | 0.9 | 3.2 % |
| 100, 5 KB each | all | 1,467 | 1,449 | 121 | 3.3 % |
| 100, 5 KB each | some | 87.2 | 78 | 7.2 | 1.8 % |
| 100, 5 KB each | none | 17.7 | 2 | 1.5 | 0.7 % |
| 1,000, 10 minutes | all | 593 | 577 | 48.9 | 3.1 % |

The 10 minutes, KB/s per minute: 571, 567, 570, 670, 582, 573, 664, 578, 572, 581. `node_snapshots` with indexes: 17.2 MB at
every one of the eleven samples; dead rows about 10,000 throughout, autovacuum once a minute; 1,261,923 of 1,261,923 updates
stayed in their page. Disk free 368 to 376 GB during all cases. Every case ended with 10 nodes of the expected row count,
numbered without gaps. A first pair of wide cases counted the probe's own source TOAST as the database's and was run again;
those two lines in the raw file (3,174 and 162 KB/s) are not used.

# Source change to screen (task 4.14, 2026-12-30)

Chromium, 1280 px wide, the owner's open dashboard on the Vite dev server (HTTP/1.1), 3 table panels per pipeline, 100 rows,
real 5 s schedules, default limits and tick, two backends on one database (the page's requests to the first). Each pipeline's
source was changed every 9 to 17 s for 2 minutes; a change counts when all three cards show it. Raw: `sched/screen.jsonl`,
script `sched/screen.mjs` (lane scratch).

| pipelines | changes (not shown) | change to screen: median, p95, slowest | over 10 s | requests a minute | refused | gap between finished runs: p50, max |
|---|---|---|---|---|---|---|
| 1 | 9 (0) | 1.8, 5.0, 5.0 s | 0 | 14 | 0 | 5.00, 5.05 s |
| 3 | 30 (0) | 3.9, 6.9, 7.0 s | 0 | 28 | 0 | 5.00, 5.07 s |
| 10, first | 94 (0) | 5.0, 7.2, 7.6 s | 0 | 37 | 0 | 5.00, 5.11 s |
| 10, second | 92 (0) | 4.3, 7.0, 7.5 s | 0 | 37 | 0 | 5.00, 5.06 s |
| 10, third | 92 (0) | 4.6, 7.2, 7.6 s | 0 | 37 | 0 | 5.00, 5.07 s |

In the first 10-pipeline case 63 page requests were refused before the measured window, because the probe's own set-up had just
used the account's minute; with a 65 s pause before opening the page (second and third) there were none.

**Equal rows for 75 s** (1 and 10 pipelines): no card stayed busy (longest spell 0.11 and 0.32 s), the dashboard's "refreshed"
time kept moving (16 and 31 values, never older than 4.8 s), and the next real change showed after 2.5 s and at most 3.9 s.

Still not measured: a real provider's delay, a production-size database, and production's schedules.

# The most a live account may save: 10 pipelines just under 1 MB each (task 6.3, 2026-12-30)

One backend on the finished code, 10 pipelines at 5 s, every row changing every run (the viewer count moves, so the sorted order
moves), one saved table each (3 Outputs on one step), 1,009,200 or 1,010,000 bytes as stored, random text, each accepted as live
by the app's own check and still live at the end. One minute each after warm-up; with rows kept, after 165 s, so that each run
also removes the oldest of the 30 kept copies. Same way of reading the log as above, in 10 s pieces where rows are kept. Raw:
`sched/limit.jsonl`, script `sched/limit.mjs`. *Full-page images* are the part of the log that depends on how often the
database checkpoints; this desktop allows 1 GB of log between checkpoints, so at these rates it checkpoints very often.

| saved per pipeline | "Keep each run's rows" | KB/s of log | GB a day | of which full-page images | Postgres CPU, one core |
|---|---|---|---|---|---|
| 1,000 rows of about 1 KB | off | 2,012 | 166 | 2 | 3.7 % |
| 200 rows of about 5 KB | off | 2,281 | 188 | 1 | 5.3 % |
| 1,000 rows of about 1 KB | on | 8,360 | 689 | 340 | 7.7 % |
| 200 rows of about 5 KB | on | 10,566 | 871 | 497 | 7.3 % |

The owner was told about 170 GB a day. With rows not kept that holds (2 % under for short rows, 11 % over for wide ones, which
are rewritten out of line). With rows kept it is 4 to 5 times as much here, and still about twice without the full-page images
(349 and 374 GB a day). The kept copies took 390 to 400 MB (10 tables, 30 copies each).
