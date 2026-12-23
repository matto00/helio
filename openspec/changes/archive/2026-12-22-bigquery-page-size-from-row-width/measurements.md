# HEL-2218 measurements

Raw runner output lives in `/home/matt/Development/helio/.concertino/runs/HEL-2218/evidence/` (named below). Every `HELIO_MEASURE=1` run is
counted; none was dropped or re-picked. The fixtures (`BigQueryMeasuredShapes`) and the method (`BigQueryReadHeapSpec`: retained heap after a
double GC minus the heap before the raw page is built, raw page dropped before the reading; `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`)
are unchanged from 508224618. W8 was added after the first readings (design D5), the other thirteen are frozen.

## Readings (bytes retained, every run)

Runs 1-3 on main (`heap-run-1..3.txt`) printed mebibytes to two decimals, so the guard uses the highest printed figure plus half a unit. Runs 4-6 are
on the refitted code (`heap-impl-run-1..3.txt`) and print exact bytes.

| Shape | Main, highest of 3 (MiB printed) | Refit run 1 | Refit run 2 | Refit run 3 | Reading used (highest) | Estimate | Estimate / reading |
| ----- | -------------------------------- | ----------- | ----------- | ----------- | ---------------------- | -------- | ------------------ |
| S8 (50 x 8 chars, 25,001 rows) | 166.05 | 174,090,568 | 174,041,048 | 174,038,608 | 174,121,288 | 193,019,402 | 1.1085 |
| S9 (9 chars) | 175.41 | 183,928,848 | 183,929,360 | 183,923,904 | 183,935,960 | 204,019,842 | 1.1092 |
| S12 (12 chars) | 175.43 | 183,927,904 | 183,933,648 | 183,950,216 | 183,956,931 | 204,019,842 | 1.1091 |
| N50 (nulls) | 89.69 | 93,960,424 | 93,985,656 | 93,979,600 | 94,052,025 | 105,015,882 | 1.1166 |
| NUM50 (25 INT64 + 25 FLOAT64) | 185.03 | 194,036,416 | 193,982,608 | 194,022,280 | 194,036,416 | 216,395,337 | 1.1152 |
| L40 (50 x 40 chars, 5,000 rows) | 40.80 | 42,783,368 | 42,783,472 | 42,783,368 | 42,787,144 | 47,411,682 | 1.1081 |
| narrow | 3.91 | 4,094,056 | 4,093,232 | 4,093,232 | 4,105,176 | 5,640,230 | 1.3739 |
| wide (2,000 rows) | 13.27 | 13,914,888 | 13,962,992 | 13,913,288 | 13,962,992 | 15,451,682 | 1.1066 |
| numbers | 10.01 | 10,485,840 | 10,485,840 | 10,487,712 | 10,501,489 | 15,160,692 | 1.4437 |
| timestamps | 4.25 | 4,439,848 | 4,441,136 | 4,489,848 | 4,489,848 | 6,160,236 | 1.3720 |
| nulls (10 columns) | 15.40 | 16,101,128 | 16,094,584 | 16,092,952 | 16,153,314 | 18,882,322 | 1.1689 |
| long text | 10.59 | 11,107,920 | 11,107,920 | 11,107,920 | 11,109,663 | 12,411,992 | 1.1172 |
| nested | 0.65 | 687,864 | 687,672 | 687,832 | 687,864 | 2,700,876 | 3.9265 |
| W8 (50 x 8 chars incl. U+0416) | not measured | 183,928,888 | 183,973,752 | 183,970,680 | 183,973,752 | 204,019,842 | 1.1090 |

Every shape keeps 1.10 or more at its highest reading; the lowest is `wide` at 1.1066 (0.6% above the margin), S8 is 1.1085. Run to run the readings
move by about 0.1% (S12 183,927,904 to 183,950,216), so the cushion is wider than the noise. The CI guard (`BigQueryRowEstimateMarginSpec`) holds
these readings as constants and fails below 1.10.

## The fit

`rowBytes = ceil(1.10 x (RowBase + sum over schema fields of (FieldEntry + cellHeap)))`, `RowBase` 118, `FieldEntry` 74, a string
`StringBase` 40 + `align8(16 + chars x w + chars / 64)` (`w` 1 for Latin-1, 2 otherwise), a number 81 up to 18 raw characters, else 150 + 1 B per raw character (a 400-digit value keeps about 0.42 B a digit; the dearer of that and the string rule is charged), null and
boolean 0, record/repeated the string rule over the text bound at two bytes a character. Measured per-object sizes (`JsString` 16, `String` 24, array
header 16; S8 is 50 x (74 + 40 + 24) + 118 = 7,018 against about 6,960 retained) carry a cushion of about 1%. The stop rule (C1) did not fire: S8 x 25,001
is 193.0 MB against 201.3 MB (95.9%).

Long text probe (task 2.5): the fixture `("t" + i) * 100000` is 9 rows of 200,000 and 31 of 300,000 characters, 11,100,000 in all (asserted in
`BigQueryReadHeapSpec`), not 200,000 each: 11,107,920 B retained is 1.0007 B a character, the plain string rule. A one-byte-in-64 slack on a long
array gives it 1.1172.

## Where 50 x 25,000 stops (`MAXROWS` lines of `green-run-2.txt`)

| 50 columns of | Rows that fit 201,326,592 B (of 25,001) | Result at row cap 25,000 |
| ------------- | ----------------------------------------- | ------------------------ |
| 8 Latin-1 characters (S8) | 25,001 | reads 25,000 rows, truncated |
| nulls (N50) | 25,001 | reads 25,000 rows, truncated |
| 9 characters (S9) | 24,670 | total-size message |
| 12 characters (S12) | 24,670 | total-size message |
| 8 characters including U+0416 (W8) | 24,670 | total-size message (a non-Latin-1 cell is a 32 B array, as a 9-character one) |
| 25 INT64 + 25 FLOAT64 (NUM50) | 23,259 | total-size message |
| 100 characters (T3) | stops at page 20 | total-size message |

W8 read test (cycle 2, spec scenario "Eight characters beyond Latin-1 meet the total"): red on main code, both modes, with the page message (1 data request,
`w8-on-main-code.txt`, run from a detached worktree at 24b4cd53a with the four changed test files copied in, removed afterwards); green now, 7 data
requests in each mode (`green-run-3.txt`).

The owner's "about 24,900 / 23,600" rows were estimated at the exact fitted ratio; the cushion above the margin (about 1%) moves them to 24,670 and
23,259. Also stated for the PR: the engine's `MaxLiveCells` (2,600,000) and `MaxPostWalkCells` (3,900,000) are not changed.

## Page requests, before and after (`green-run-2.txt`, `red-run.txt`)

| Read (row cap 25,000 unless said) | Main | Now |
| --------------------------------- | ---- | --- |
| S8, query mode | 1 request asking 10,000 rows, 8.58 MB reply, page message | 6 requests, asking 1001, 4871 x 4, 4516, all replies under 8 MiB |
| S8, table mode | 1 request asking 10,000 rows, page message | 6 requests, asking 1001, 4882 x 4, 4472 |
| S9, both modes | 1 request, page message | 7 requests, then the total-size message |
| 1 x 8,000 characters (T2), both modes | 1 request (10,000 rows, 80 MB), page message | 41 requests (523-row pages after the first), total-size message; the last page requested started at row 21,398 of 25,001 |
| 50 x 100 characters (T3), both modes | 1 request, page message | 20 requests, total-size message |
| default read (row cap 1,000), 50 columns, both modes | 1 | 1 |
| default table read, 66 columns | 1 | 2 (992 rows, then 9) |
| one row of 9,000,000 characters (T4) | 1, page message | 1, page message |

## D6: after the read

`fetchInUnit` hands its rows to `EngineSourceLoadOps` (`flattenedRows`), which has no charge of its own for a BigQuery source; the run's rows claim
is `EnginePreReadOps.rootClaim` = `bigQueryClaimBytes(cap + 1)`, `min(192 MB, 25,001 x the REST per-row rate)`, taken by `RowsUnit`, and the rows were
charged to the same account as they arrived (`BigQueryHeldRows`). Nothing is charged twice. Later limits (`RunLimits`, not changed): a 25,000-row, 50-column
frame is 1,250,000 cells (8-character text weighs 0 extra cells) against `MaxLiveCells` 2,600,000, so a source plus one more full frame is just
under; its post-walk cost is 25,000 x (50 + 6) = 1,400,000 cells, doubled by the terminal's JSON copy (2,800,000 of 3,900,000), so a pipeline retaining a
second full-size Output frame is over it and stops with the run limit. `MaxNodeRows` is 100,000. These are read from the code, not run.

## Mutations (each turns a named test red; raw output in `mutation-*.txt`)

| # | Mutation | Red tests |
| - | -------- | --------- |
| 1 | page = `min(remaining, 10000)` (`mutation-1-rule-min-want-10000.txt`) | T1, T1b, T2, T3 (both modes), 66-column read |
| 2 | target = the full limit (`mutation-2-target-full-limit.txt`) | `BigQueryPageSizeSpec` target and size tests, 66-column read |
| 3 | running maximum replaced by the last page (`mutation-3-last-page-not-max.txt`) | `BigQueryPageSizeSpec` "only grow", T7 (both modes) |
| 4 | seed without `SeedCap` (`mutation-4-seed-without-seedcap.txt`) | T1, T1b, T2, T3, T7, seed tests |
| 5 | seed cap 1,000 (`mutation-5-seedcap-1000.txt`) | seed tests, default 50-column read in both modes |
| 6 | `HeapMargin` 1.05 (`mutation-6-margin-1.05.txt`) | the margin guard for nine shapes, the fit and row-estimate tests |
| 7 | `bodyBytes` not set, -1 (`mutation-7-bodybytes-unset.txt`) | T1 (both modes: pages stay at the seed size) |
| 8 | retry a page-limit refusal (`mutation-8-retry-on-page-message.txt`) | T4 (both modes) |
