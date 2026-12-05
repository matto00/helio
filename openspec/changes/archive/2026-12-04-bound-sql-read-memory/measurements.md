# Measurements: bounding the heap of a SQL read (HEL-1963)

Method (HEL-1012's `LargeReadHeapSpec`): double GC before, a background after-GC sampler during the read, MB = 1,048,576 bytes, `nice -n 19`,
`-J-Xmx3g`, one measurement JVM at a time. Data are deterministic (`SqlReadShapes`, one `generate_series` statement per shape, no `random()`).
Every shape is measured through the driver (row-loop peak) and then through the engine's conversion (`JsonFlattener.detectMapPaths` +
`PipelineRowJson.jsRowToRow`, JSON rows held live: full-path peak). Raw reports: `evidence/before-heap.txt`, `evidence/after-heap.txt`,
`evidence/before-timing.txt`, `evidence/after-timing.txt`. Note: HEL-1012's S4 (43.4 MB) was a synthetic in-memory `Seq[Map]`, not a JDBC read;
R1 here is the same shape read through JDBC (BEFORE 43.5 MB row-loop, 44.7 MB full path).

STATUS: the AFTER numbers are from the shipped read path (`SqlRowReader`) and the coefficients are fitted on them. They were measured with the limits
in the interim holder, then every R/B/W shape that decides a rule was re-run after the main merge and the move into `SourceReadLimits`
(`evidence/after-heap-after-move-to-SourceReadLimits.txt`): same digests, B1 78.1, B2 132.1, W1 95.3 MB, identical outcomes.

## Shapes, BEFORE (main's path) and AFTER (shipped path)

Full-path peak, MB. BEFORE "ADMITTED" = read in full. R shapes carry the identity digest (first 12 hex digits; full literals in `SqlReadShapesSpec`,
asserted equal AFTER).

| Shape | BEFORE | AFTER | AFTER outcome | digest |
|---|---|---|---|---|
| W1 25,001 x text 64 KiB (1.6 GB) | OOM (`OutOfMemoryError`, 2,702 MB at the 3 GiB fork) | 117.7 | refused, budget message | |
| W2 25,001 x 10 text 2 KiB (500 MB) | 608.9 | 64.1 | refused, budget message | |
| W3 1 row, one 100 MiB text | 102.0 (admitted) | 0.1 | refused before allocation, batch message | |
| W4 1,001 x bytea 1 MiB | driver failed "SQL execution failed" after 3,043 MB (out of memory) | 32.1 | refused, batch message | |
| W5 25,001 x jsonb 8 KiB | 301.7 | 72.1 | refused, budget message | |
| W6 500 x text 70 KiB (35 MB) | 34.5 (admitted) | 14.7 | refused by the per-batch limit (the stated trade-off) | |
| R1 25,001 x 10 x 20 chars | 44.7 | 44.6 | admitted | 89d285b217c0 |
| R2 25,001 x 20 wide business cols | 78.2 | 78.5 | admitted | 84389ac73521 |
| R3 25,001 x 3 cols, 1 KiB text | 32.8 | 33.0 | admitted | 384500abf254 |
| R4 1,000 x 30 mixed | 4.6 | 4.6 | admitted | 91e52e47d822 |
| R5 25,001 x json 2 KiB | 55.3 | 55.7 | admitted | 6eeab705e2f5 |
| R6 5,000 x text 6-12 KiB growing | 45.7 | 45.1 | admitted | ad51a765609b |
| R7 100 x 100 B then 5,900 x 8 KiB | 47.7 | 47.6 | admitted | 9009fb6b0295 |
| R8 2,000 x jsonb 32 KiB | 64.2 | 63.7 | admitted | 59f7c45cc1ed |
| B1 25,000 x text 3,000 chars | 81-85 (3,150-3,300 chars) | 78.1 | admitted (est 157.4 + 32 reserve = 189.4 MB) | |
| B1-over 25,000 x text 3,250 chars | | 39.9 | refused, budget message | |
| B2 25,000 x 28 numeric + 4 short text | 144.7 (30 numeric, BEFORE) | 132.5 | admitted (est 154.5 + 32 = 186.5 MB) | |
| B2-over 25,000 x 32 numeric + 4 text | | 85.3 | refused, budget message | |

W1 and W2 AFTER peaks are the in-read peak at the moment of refusal (driver batch plus the kept rows up to the estimate), all at or below 192 MB.
The largest AFTER peak of any shape, admitted or refused, is 132.5 MB (B2).

## Decision-rule outcomes (D6, on the AFTER numbers)

- every R shape (R1-R8, including the non-uniform R6/R7 and the medium-document R8) admitted with its recorded digest: yes;
- B1 and B2 admitted with full-path peaks at or below 192 MB: yes (78.1 and 132.5; B2 re-run twice, 144.8-144.9 at the 30-column size before the
  fit moved to 28 columns, 132.2-132.5 after);
- B1-over and B2-over refused: yes; every W shape refused with a full-path peak at or below 192 MB: yes (117.7 max, W1);
- W3 heap growth: 0.1 MB for a 100 MiB value (refused before allocation);
- both D4 fit conditions on every admitted shape: yes, below.

## D4 fit (coefficients, AUTHORITATIVE on the AFTER peaks)

`SqlRowOverheadBytes` 256, `SqlValueOverheadBytes` 144, `SqlBytesPerChar` 2, `SqlNumberBytes` 200 (an integer/long column is priced as a number too).
Condition 1: estimate alone >= 1.10 x (full-path peak - driver-batch bytes); condition 2: estimate + reserve (32 MiB) >= 1.10 x peak.
Driver-batch bytes = min(32 MiB, min(rows, 500) x average DataRow wire bytes).

| Shape | est MB | peak MB | batch MB | 1.10 x (peak - batch) | cond 1 | cond 2 |
|---|---|---|---|---|---|---|
| R1 | 50.0 | 44.6 | 0.1 | 48.9 | yes (binding, 2%) | yes |
| R2 | 112.3 | 78.5 | 0.3 | 86.0 | yes | yes |
| R3 | 67.5 | 33.0 | 0.5 | 35.7 | yes | yes |
| R4 | 6.0 | 4.6 | 0.2 | 4.8 | yes | yes |
| R5 | 112.4 | 55.7 | 1.0 | 60.2 | yes | yes |
| R6 | 90.6 | 45.1 | 3.0 | 46.3 | yes | yes |
| R7 | 95.6 | 47.6 | 2.0 | 50.2 | yes | yes |
| R8 | 126.2 | 63.7 | 16.0 | 52.4 | yes | yes |
| B1 | 157.4 | 78.1 | 1.4 | 84.3 | yes | yes |
| B2 | 154.5 | 132.5 | 0.1 | 145.6 | yes (6%) | yes |

Fit iterations (kept as evidence): `SqlNumberBytes` 216 (provisional) -> 190 failed condition 1 on B2 (est 156.9 < 159.2; `evidence/after-heap-fit-iteration-number190.txt`)
-> 200 holds. `SqlBytesPerChar` stays at the design's starting point of 2 (UTF-16 worst case): every measured shape is Latin-1 (1 byte per char on the heap), so these
shapes cannot discriminate between 1 and 2, and 1 would under-price any text holding a non-Latin-1 character; a value of 1 was NOT tried (a judgment
call against the design's "smallest first" rule, flagged in the report). The estimate is an upper
bound by design: compact Latin-1 strings cost about 1 byte per char, so a text-heavy read is refused at roughly twice its measured heap (B1 measures
78.1 MB while its estimate is 157.4 MB); non-Latin-1 text costs the full 2.

## Round trips and latency (D2, STOP rule: AFTER no more than 1.0 s slower than BEFORE through a 10 ms delaying proxy)

R1 and R2 at 25,001 rows, three reads each, a forwarder adding 10 ms to each server-to-client turn (`DelayingTcpProxy`):

| | loopback | 10 ms proxy | turns over 3 reads |
|---|---|---|---|
| R1 BEFORE | 0.14 / 0.14 / 0.12 s | 0.16 s | 15 |
| R1 AFTER | 0.14 / 0.14 / 0.13 s | 0.65 s | 162 |
| R2 BEFORE | 0.18 / 0.18 / 0.16 s | 0.21 s | 15 |
| R2 AFTER | 0.18 / 0.19 / 0.17 s | 0.68 s | 162 |

AFTER minus BEFORE at 10 ms: 0.49 s (R1) and 0.47 s (R2), under 1.0 s. About 54 turns per read (about 50 batches of 500 rows plus the handshake).

## Stated trade-offs and residuals

- A PostgreSQL read is refused by the fetch limit exactly when some batch of 500 consecutive rows holds more than 32 MiB of wire data (average over about
  64 KiB), or one row alone is over 32 MiB. W6 (500 documents of 70 KiB, about 35 MB, well inside the 192 MB budget) is refused for that reason: the
  per-batch counter of pgjdbc is what bounds the driver's buffer, and it cannot be told the budget. Rows averaging under about 64 KiB are never refused
  by the fetch limit however their width varies between batches (R6 and R7 prove it); the D4 budget then governs the total.
- Per-instance residual (D7): the 192 MB budget is per read. It does not bound how many SQL reads run at once on one instance, which is true today of
  every source kind and is priced per run elsewhere by `RunLimits`.
- MySQL rests on the same `JsValue` construction with a smaller reserve (8 MiB, one row). One-off evidence on MariaDB (Connector/J 8.3.0, server
  `max_allowed_packet` 64 MiB): a B1-sized read (3,180 chars) was admitted BEFORE with a 83.6 MB full-path peak and a 3,400-char read 103.4 MB
  (`evidence/before-mysql-b1.txt`, on main's unbounded path, so these are provisional like every BEFORE fit); on the shipped mysql path
  (`evidence/after-mysql-b1.txt`): the same 25,000 x 3,000-char read is admitted with a 79.6 MB full-path peak (est 157.4 MB + the 8 MiB reserve) and
  the 3,600-char read is refused with the budget message (17.1 MB peak). B2 on mysql was not measured separately (the same `JsValue` construction as
  PostgreSQL, which is measured).

## Probes (tasks 1.2, 1.3)

pgjdbc 42.7.13: `evidence/probe-1.2-*.txt` (every Execute carries limit 500; `adaptiveFetch` off; `maxResultBuffer` is per batch; the refusal is SQLSTATE
08S01 "Result set exceeded maxResultBuffer limit", closes the connection, allocates nothing: 0.0 MB heap growth for a 100 MiB value; a server-terminated
connection is 57P01, so the detection key is 08S01 AND "maxResultBuffer").

Connector/J 8.3.0 against MariaDB 13.0.2 (`evidence/probe-1.3-mariadb-connectorj.txt`, client `maxAllowedPacket` 8 MiB, server 64 MiB): a 20 MiB LONGTEXT
is refused with `PacketTooBigException` in 57 ms with 0.0 MB heap growth (the client value wins, nothing allocated); a 7 MiB value reads normally; the
production cleanup (abort first, then close) takes 0-1 ms with 0.0 MB growth after the refusal and after an early stop at row 100 of 25,000 4 KiB rows;
a row stalled mid-stream (row 101 sleeps 15 s) is stopped by the scheduled abort at 2.0 s (read 2,001 ms, cleanup 0 ms) where the per-row check alone ran
15.0 s. No D3 stop rule tripped.

## Open

- mysql B2 AFTER was not measured (above). `SqlBytesPerChar` 1 was not tried (above).
