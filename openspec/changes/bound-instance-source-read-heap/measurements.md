# Measurements: bounding the per-instance heap of concurrent source reads (HEL-1987)

Method (HEL-1963's): double GC before, after-GC sampler, MB = 1,048,576 bytes, `nice -n 19 sbt -J-Xmx3g`, one measurement JVM at a time, at most 4 concurrent
reads. Specs (test sources only; gated by `HELIO_ROWS_HEAP_EVIDENCE_PATH` / `HELIO_SQL_HEAP_EVIDENCE_PATH`): `SourceRowsKeptHeapSpec`,
`SourceRowsConcurrentHeapSpec` (BEFORE), `SourceRowsAfterHeapSpec` (AFTER), `SourceRowsShapes`, and HEL-1963's `SqlReadHeapSpec`. BEFORE base: main 9004b57f4.
Raw reports: `evidence/kept-before.txt`, `evidence/concurrent-and-scaled-before.txt`, `evidence/idle-heap-and-sql-before.txt`, `evidence/fit-output.txt`,
`evidence/after-concurrent-scaled-h.txt`, `evidence/mutations-and-red-2.3-2.7.txt`.

## Stated per-instance bound (AFTER, D8)

`heap(source reads in flight and the rows they keep until taken over) <= 256 (REST bodies) + 384 (REST parse) + 122 (opt-in permit) + 352 (rows pool, owner-ruled)`
= 1,114 MB of the 1,536 MB prod heap, beside the draft preview's 192 MB (1,306 MB). One-of-each arithmetic, explicitly not an instance bound once two runs
walk: `640 + 122 + 192 + 352 + 104 (measured idle) + 192 (one run walk) = 1,602 MB`, a margin of **-66 MB** (owner-accepted, option B, design D12).
Not bounded per instance, said plainly: **run walks** (frames after the walk takes them are priced per run by `RunLimits`, up to 3 runs per user and any number
of users), the raw input a CSV/text/PDF/dataset load holds before its claim (CSV at the 15 MiB cap: 16 MB of bytes; no limit on how many pre-reads run at once),
the sample's cut of its up-to-25,000 loaded rows to 1,000 after its unit closed, and the REST preview/infer pages (one page, at most 100 rows kept, covered by the
parse pools only).

## BEFORE: heap a read keeps, per kind (full = JSON rows + engine rows live, kept = engine rows only)

| Kind / shape | rows | full MB | kept MB | full B/row |
|---|---:|---:|---:|---:|
| REST Sleeper default cap | 1,000 | 4.5 | 3.1 | 4,693 |
| REST Sleeper S3 paged (4 pages) | 25,000 | 110.0 | 75.0 | 4,612 |
| REST S2 flat opt-in single | 25,000 | 55.6 | 38.5 | 2,331 |
| REST R2 nested orders paged | 25,000 | 142.2 | 44.3 | 5,964 |
| REST R3 40-field wide single (worst) | 25,000 | 153.9 | 99.4 | 6,456 |
| REST R4 pairs / R5 4 KB text (4,000) / S5d | 25,000 / 4,000 / 25,000 | 9.9 / 18.3 / 19.7 | 2.2 / 16.6 / 8.1 | 417 / 4,790 / 825 |
| CSV C1 50,000 x 6 (2.6 MiB) | 50,000 | 25.7 (peak) | 21.7 | |
| CSV C2 / C3 / C4 (14.4-14.6 MiB) | 15,000 / 1,000 / 50,000 | 51.6 / 52.2 / 33.8 | 35.6 / 36.2 / 17.8 | |
| Dataset D1 / D2 / D3 (cap 500 rows) | 500 | 1.19 / 10.38 / 4.39 | 0.83 / 6.70 / 4.28 | |
| SQL R1, R2, R3, R5, B1, B2 (25,000 rows) | 25,001 | 44.7, 78.2, 33.1, 55.7, 78.2, 132.7 | | est 2.05-6.45 KiB/row |

## BEFORE vs AFTER: worst concurrent case (4 concurrent reads, the machine cap)

| Scenario (4 workers) | BEFORE peak held heap (3 GiB JVM) | AFTER peak heap (352 MB pool) | AFTER outcome and waits |
|---|---:|---:|---|
| 4 x B2 SQL (25,000 x 28) | 528.5 MB | **147.6 MB** (pool peak 346.5 MB) | all complete, one at a time (claim 192 MB each): 1.0 / 1.3 / 1.8 / 2.2 s |
| 2 x B2 + REST R3 25,000 + CSV 14.6 MiB | 470.2 MB | **197.6 MB** (pool peak 346.5 MB) | all complete: 1.9 / 2.2 / 1.0 / 0.3 s |
| 4 x REST R3 25,000 (195 MB claim each) | 615.8 MB | **147.9 MB** (pool peak 195.3 MB) | all complete: 2.6 / 1.8 / 1.0 / 3.3 s |
| 4 x B2 8,000 rows (claim about 88 MB each) | not measured | 131.0 MB (pool peak 349.9 MB) | all four admitted together, 0.6 s |

Scaled proof, forked test JVM `-Xmx400m` (400/1536 of the prod heap) with an injected 92 MB pool (352 x 400/1536):

| Scenario | BEFORE | AFTER |
|---|---|---|
| 4 x B2 | `OutOfMemoryError` | no OOM, peak heap 22.8 MB, all four refused busy in 0.3-0.9 s (the claim is capped at the pool, the growth is refused at once) |
| 4 x REST R3 | `OutOfMemoryError` | no OOM, peak 121.2 MB, busy in 0.3-0.9 s |
| 2 x B2 + REST + CSV | `OutOfMemoryError` | no OOM, peak 127.7 MB: three busy (0.3-0.8 s), the CSV (92 MB pool) completes in 0.9 s |
| 4 x B2 8,000 rows | not measured | no OOM, peak 32.6 MB, all four complete one at a time (0.4-0.9 s) |

Nothing stalled past its wait bound. The BEFORE ceiling at the prod heap is about 11 concurrent B2 reads (1,536 - 104 idle) / 132.7); AFTER, the pool admits one 25,000-row B2 read at a time (2 x 192 > 352).

## The four accepted busy-failure modes, re-measured (design D12.5)

1. **Serialisation of large reads across tenants.** AFTER 4 x B2 25,000 rows: the claim is 192 MB, so only one runs at a time and the four finish at 1.0 / 1.3 / 1.8 / 2.2 s
   (each read is about 0.5 s). 4 x REST R3 25,000 (claim 195 MB): 1.0-3.3 s. With slow holders the waiter fails at its bound: a request-bound waiter after 10 s,
   a background waiter after 30 s (the SQL whole-read deadline is 30 s, a paged REST read up to 120 s); measured in (2) below with a slow upstream.
2. **A per-instance concurrency ceiling at the DEFAULT row cap.** A default-cap PostgreSQL read claims 32 MiB + 1,001 x 7.1 KiB = 38.9 MiB: **9** concurrent at 352 MB
   (a MySQL read: 8 + 6.9 = 14.9 MiB, **23**). Measured on a scaled 100 MB pool (ceiling 2) with four default-cap 30-column reads: fast upstream, all four complete
   (0.2-0.3 s, no read waits more than 0.3 s); slow upstream (2,000 ms per turn, a 12 s read): two complete, two fail BUSY at exactly **10.0 s** (the request bound).
3. **A read that outgrows its claim while the pool is full fails at once.** A claim is capped at the pool and growth never waits, so a read whose estimate passes its claim fails
   the moment `charge` finds the pool full: measured in the scaled proof (B2 and REST R3 over a 92 MB pool refused in 0.3-0.9 s, holding nothing: pool in use 0.0 MB at the end)
   and pinned by `SourceRowsSqlSpec` and `SourceRowsRestSpec`. An idle instance always grants it (a claim that fits the free capacity is granted).
4. **A request whose earlier claims were slow leaves its later secondary claims a near-zero wait.** One absolute 10 s deadline is shared by the run's group claim and every
   secondary claim of the request (`ClaimBudget.requestDeadline`, `remaining()` is 0 once it has passed, and `acquire` with a zero wait refuses at once). Pinned by
   `SourceRowsPoolSpec` ("give every claim of one request the same absolute deadline"); the real-timeout two-join route case of task 2.6 was NOT written (see the report).

## Realistic concurrent workloads, END TO END (cycle 2; `evidence/after-cycle2-workloads-textpdf-mutations.txt`)

Through `InProcessExecutionBackend.execute` / the engine's standalone unit, real embedded PostgreSQL, a real REST driver against a local paged stub, real CSV and
dataset loads, the real 352 MB pool, five repetitions each, at most 4 reads at once.

| Workload | Shape and concurrency | Outcome | Waits |
|---|---|---|---|
| (c) fast REST | one run: 2 x R2 SQL 25,001 rows (claim 192 MB each) + 2 x paged Sleeper 5,000 rows (claim 40 MB each); claims 464 MB, group capped at 352 MB | 5 of 5 ok, never refused | 0.4-0.8 s; pool peak 352 MB |
| (c) slow REST | the same, REST upstream 1,000 ms a page (6.3 s of REST reading beside 0.5 s SQL reads) | 5 of 5 ok, never refused | 6.3-6.8 s (the REST reads) |
| (d) | (c) running plus a SQL sample (standalone, default cap) 300 ms in | 5 of 5 ok both | sample 0.2-0.5 s |
| (f), scaled to the machine cap | 2 CSV runs (2 MiB) + 1 dataset run + 1 R1 25,001-row SQL run, 4 concurrent | 5 of 5 ok, all | 0.0-0.3 s; pool peak 227 MB |
| (g), scaled to the machine cap | a 25,000-row R2 SQL secondary load + 3 R1 25,001-row SQL runs, 4 concurrent | 5 of 5 ok, all | 0.3-0.9 s; pool peak 304 MB |

(f) and (g) are stated at 4 concurrent reads, not the design's 4 CSV + dataset + (b) = 9 and 1 + (b) = 5, because of the 4-read machine cap.
**D4a (largest claim first).** With the cycle-1 open-order allotment (c) was REFUSED busy on an idle pool in every root order tried
(`evidence/red-cycle2-d4a-group-allotment.txt`, a fake-loader spec with the real claims and charges). The fix: inside a run's group the file/dataset roots are charged
first and the remote roots take their shares largest claim first (ties by root position), a root starts when the free share covers its WHOLE claim or when no sibling is
running (cycle 3; the cycle-2 rule, a 4 MiB start minimum, started a late root with a fragment when the smaller-share SQL root finished first and refused (c) on an idle pool
in that completion order: `evidence/red-cycle3-allotment-race-and-wait-bound.txt`, latch-ordered), and a root that cannot start yet waits inside the unit (not a pool
acquisition) for a sibling to finish, whose surplus returns to the group's free share; that wait is bounded by the unit's claim budget (10 s shared per request, 30 s per
background claim) and ends in the curated busy refusal. Consequence, stated: in a capped group the two large SQL roots run one after the other, so (c) takes about 0.6-0.8 s
instead of 0.4-0.5 s with a fast REST upstream. Re-measured after the cycle-3 rule, 5 repetitions each: (c) fast REST upstream 0.6-0.8 s, (c) REST upstream 1,000 ms a page
6.5-6.7 s, (d) run 0.5-0.9 s with its sample 0.3-0.5 s: never refused (`evidence/after-cycle3-workloads.txt`). Mixed runs therefore load their file/dataset roots before their remote roots (latency of the
file parses) and a saved step preview's group claims the full row cap. Deviation from design D4a's text: the start order is largest claim first, not root position
order, because position order refused (c) in the orders that put the small roots first.

## The fifth busy mode (owner ruling C, 2026-12-06T10:03Z): a slow FIRST large root of a capped group

Workload (c) with the first 25,000-row SQL root slowed through HEL-1963's `DelayingTcpProxy` (300 ms a server-to-client turn, a read of about 16-17 s), real 352 MB pool,
3 repetitions each (`SourceRowsWorkloadSpec` scenarios `c-slowsql`, `c-slowsql-bg`; `evidence/red-cycle4-ruling-c.txt` has the measurement on the cycle-3 code, `evidence/after-cycle4-ruling-c.txt` after):

| Case | Cycle-3 code | After ruling C |
|---|---|---|
| request-bound (10 s shared budget) | refused busy at 10.0 s, 3 of 3 (sql2 twice, rest2 once: the small REST roots were refused too) | refused busy at 10.0 s, 3 of 3, always the second large root (`sql2`); the REST roots start ahead of it and are not refused |
| background (30 s per claim) | ok 16.8-17.7 s (a SQL first root cannot outlast the 30 s budget: its own deadline is 30 s) | ok 16.7-17.5 s |
| a 2,000 ms-a-turn first root (about 100 s read, stopped by its own 30 s deadline) | refused busy at 10.0 s request-bound, at 30.0 s background | not re-run after the change (by construction a background run waits for the sibling's own deadline; the run then fails with the sibling's own deadline error, not a busy refusal) |

So the fifth mode as ruled: a request-bound run whose large roots must run one after the other fails busy when the first outlasts the 10 s claim budget, on an otherwise idle
instance (before HEL-1987 it succeeded if its slowest root finished inside Pekko's 20 s). The background guarantee (a queued large root outlasts a 30 s bound waiting for its
sibling, and the run succeeds) and the small-root bypass are pinned by latch-ordered cases with an injected 300 ms bound (`SourceRowsGroupAllotmentSpec`, red on the cycle-3 code,
mutations B1 (head-of-line barrier restored) and B2 (background timeout restored) turn them red). The (c), (d) workloads re-measured after ruling C: (c) fast REST 0.6-0.9 s, (c)
slow REST 6.4-6.8 s, ok every repetition.

## Workload (i) and the fairness mode (final-gate round 1; RULED 2026-12-06T17:29Z, option 2: fairness 10,000 ms; design D9 (ix))

**AFTER row at the ruled value (10,000 ms), `evidence/final2-fairness-10s.txt`:** scenario a (large granted at 8.2 s, 49 small claims): 49 granted, **0 refused** (16 queued over 1 s,
max wait 6.0 s); scenario b (large times out at 30 s, 89 small claims): 69 granted, **20 refused** (arrivals 10.5-20.0 s; 29 queued over 1 s, max wait 9.5 s). These 20 are the accepted
sixth busy mode. The table below was measured at the 1,000 ms candidate and at the options.

`SourceRowsFairnessWorkloadSpec`, ruled pool (352 MB) and fairness (1,000 ms), real clock: a 300 MB holder, a waiting 352 MB BACKGROUND group claim (30 s bound), and a trickle of
39 MB REQUEST-BOUND claims (10 s bound). Raw lines: `evidence/final1-fairness-leave-and-workload-i.txt`.

| Case | Small claims granted | Refused at the 10 s bound | Notes |
|---|---:|---:|---|
| a, 1,000 ms (ruled), large granted at 8.0 s, holds 6 s, 49 arrivals | 37 | 12 (arrivals 1.25-4.0 s) | 32 queued over 1 s, max wait 9.8 s |
| a, fairness 10,000 ms | 49 | 0 | max wait 6.0 s |
| a, fairness off | 49 | 0 | the pool is full while the large claim holds it |
| b, 1,000 ms WITH the leave re-walk, large times out at 30 s, 89 arrivals | 51 | 38 (arrivals 1.5-20 s) | |
| b, 1,000 ms WITHOUT the re-walk (the defect) | 21 | 68 | 30 more claims stranded after the aged claim left |
| b, fairness 10,000 ms | 69 | 20 (arrivals 10.5-20 s) | |
| b, fairness off | 89 | 0 | max wait 1 ms |

The re-walk fix (a waiter that leaves, by timeout or cancel, re-checks the waiters it blocked) changes only scenario b (68 refusals to 38); scenario a is identical with and without it.
The options for the owner, with these numbers, are in design D9 (ix).

## Fits (task 1.6, at >= 1.10 x the measured in-read peak; `evidence/fit-output.txt`) and how text and PDF map

- `restRowBytes` = 8 B x rows + 152 B x values + 36 B x keys + 2 B x string chars; passes every REST shape (ratios 1.10-1.84) and every dataset shape (1.39-1.92): no separate dataset coefficient.
- CSV: the ruled three-term estimator 8 B/row + 76 B/cell + 2.45 B/byte fits C1-C5 at 1.10-1.18 (`CsvLimits.scan` counts rows and cells before the claim). **Text** maps to one row of three cells
  (8 + 3 x 76 + 2.45 B/byte). MEASURED on real files (estimate / peak with the bytes still referenced): 15 MiB ASCII 1.15, 5 MiB Latin-1 (2 B in UTF-8, 1 B on the heap) 1.22, 15 MiB CJK
  (3 B in UTF-8, 2 B on the heap) 1.31; a 1 MiB file is UNDER-estimated (2.45 MB against a 4.0 MB peak, ratio 0.61: about 1.5 MB of fixed overhead of the decode, below the 10 % margin
  at small sizes and irrelevant to a 352 MB pool).
  **PDF** maps to one row of six cells until the pages are known, then is trued up after extraction to 8 + 6 x 76 + 2 x characterCount per page row (`SourceReadLimits.csvClaimBytes` plus 2 B per
  character; a non-waiting grow that may refuse busy). MEASURED with PDFBox-built files: the estimate BEFORE the load is 10-50 times too small (a 0.09 MiB, 400-page file extracts 1.8 million
  characters: 0.21 MB before, 3.69 MB after the true-up, peak 1.96 MB, post/peak 1.89; a 0.02 MiB compressible file extracts 2 million characters: 0.05 MB before, 3.86 MB after, post/peak
  1.97), so the true-up is what bounds a PDF; the transient extracted text is in heap before it is charged (a residual: a PDF's text is not bounded by its bytes, pre-existing, not changed here).
- SQL: claim = driver reserve + min(budget - reserve, maxRows x 7.1 KiB); measured est/row 2.05-6.45 KiB at 25,000 rows (R6-R8 16-65 KiB at small caps overflow any per-row figure and rely on the non-waiting grow).

## Idle backend live heap

104.5 MiB then 103.7 MiB after GC (G1 dev JVM, lane DB).

## D7 and D9 (owner-ruled)

Rule 2 capacity maximum with the measured idle heap is 286 MB; the owner ruled 352 MB (option B): margin -66 MB on the one-of-each sum (not an instance bound once two runs walk). A run whose
two large roots claim more than 352 MB (B2 SQL + R3 REST: 373 MB) fails busy even alone (D9 iii).

## Residuals and what was not measured

- Run walks per instance (follow-up triage at Delivery); the pre-existing gap that HEL-1961's 30 s REST pool waits exceed Pekko's 20 s request timeout on synchronous routes.
- Real-timeout cases (cycle 2): the sample against a held-full pool answers `503` + `Retry-After: 10` + the curated body after about 10 s for a CSV, a dataset and a SQL source, and through a
  server bound on a real port the client receives it before Pekko's 20 s request timeout (`SourceRowsSampleBusySpec`; red when the sample is given the 30 s background wait: the bound server then
  answers Pekko's generic 503 with no `Retry-After`); the two-join walk fails its second secondary claim at the shared deadline (`SourceRowsJoinDeadlineSpec`, red under per-claim waits: 1.61 s against 1.0 s).
- Not measured: MySQL B2, workload (i) fairness against a continuous trickle (pinned by `SourceRowsPoolSpec` with an injected clock), a REST source in the sample busy spec, dry-run / step-preview /
  SQL refresh-preview-infer / real-run errorLog route cases (they share the classification and the engine unit pinned above; the SQL driver's direct callers keep the shared pool).
