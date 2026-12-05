## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63. The planning artifacts are untracked in the change dir.
Sibling PR #1370 is `OPEN` at 9007eaf2618c0a73d1ababc880eac2fee01388af (`gh pr view 1370 --json state,headRefOid`).
My probes and bytecode listings are in the main checkout's `.concertino/scratch/HEL-1963/skeptic4/`
(`AdaptiveProbe{,2,3,4,5}.java`, `afc.txt`, `pgs.txt`, `qei.txt`, `rs.txt`). All of them ran against the lane DB
`helio_hel1963` with pgjdbc 42.7.13 from the coursier cache.

### Round-3 change request and notes: status

| Item | Status |
|------|--------|
| CR 1 (a) cost model | Addressed. D2 "Round-trip cost" gives the added time at 1, 10 and 50 ms. |
| CR 1 (b) batch size chosen with the cost in view | Addressed on paper (adaptive fetch, min 10, max 5000, fallback). **The probes below show the adaptive choice reverses the per-batch trade-off for medium rows. See CR 1.** |
| CR 1 (c) timed through a delaying proxy, before and after | Addressed. Tasks 1.1 and 5.1 time it through a 10 ms proxy. |
| CR 1 (d) a decision | Addressed. STOP if AFTER is more than 1.0 s slower. |
| Note: driver-batch bytes definition | Addressed (D4 condition 1). |
| Note: B2 sizing | Addressed (30-50 numeric columns). |
| Note: MySQL inference made evidence | Addressed (D4, task 1.3, B1-sized MariaDB read). |
| Note: spec sentence | Addressed ("the row or batch that crosses the limit"). |

### What I verified (with evidence)

- **pgjdbc adaptive fetch exists and sizes batches as D2 says.** `AdaptiveFetchCache.updateQueryFetchSize`
  (`afc.txt`) is a no-op unless `adaptiveFetch` is set and `maximumResultBufferSize != -1`, so it needs
  `maxResultBuffer`. It updates only when the new row size is larger than the stored one ("largest row seen"). It
  computes `maximumResultBufferSize / maxRowSize`, clamped by `adjustMaximumFetchSize` and `adjustMinimumFetchSize`.
  `QueryExecutorImpl` (`qei.txt:4966-4975, 5070-5079`) feeds it `PGStream.getMaxRowSizeBytes()` after each batch.
  `PgResultSet.next` (`rs.txt:1833-1877`) uses `getAdaptiveFetchSize` for the next `fetch`, still clamped by `maxRows`.
  `PgStatement` takes `adaptiveFetch` from the connection (`st.txt:153`).
- **Large rows are still refused before allocation.** In `PGStream.receiveTupleV3` (`pgs.txt`), the value passed to
  `setMaxRowSizeBytes` is the same value passed to `increaseByteCounter`. The counter runs before any per-column
  `byte[]` is allocated. The check is `count > maxResultBuffer`, which throws `PSQLException` with
  `PSQLState.COMMUNICATION_ERROR` (08S01), and the message goes through `GT.tr`.
- **Live batch sizes (JUL FINEST, `AdaptiveProbe5`).** 20,000 narrow rows followed by 5,000 rows of 8 KiB produced
  `Execute limit=100, 5,000 x4, 4,093, 807`. So adaptive fetch is active on a forward-only `PreparedStatement` with
  autocommit off and `setMaxRows(25000)`, and narrow rows get 5,000-row batches as D2 expects.
- **Round-trip cost for R1/R2-like narrow rows.** 25,000 rows take about 6 round trips (100, then 5,000s), so the
  1.0 s STOP is comfortably met.
- **The adaptive batch packs to exactly `maxResultBuffer`, with no headroom, once rows are wider than
  `SqlFetchBufferBytes / SqlFetchRowsMax`** (32 MiB / 5,000, about 6.7 KiB). Any later row a few bytes wider than the
  widest row of the earlier batches then pushes the batch over the limit and the whole read is refused. The results
  below are with `maxResultBuffer` 32 MiB, adaptive min 10, max 5,000 and initial size 100, as in D2:

  | Shape | Wire size | Adaptive (D2) | Fixed 100 | Adaptive, max 1,000 |
  |---|---|---|---|---|
  | 100 rows x 100 B, then 5,900 rows x 8 KiB (`skew2`) | about 48 MB | **REFUSED**: `Received: 33561721; Current limit: 33554432`; batch 2 = 5,000 wide rows | OK | OK |
  | `select g, repeat('b',8192) ... 25,000` | | **REFUSED** on batch 4 (`limit=100, 4,094, 4,094, 4,094`, received 33,556,807) | OK | OK |
  | the same, 8,000, 9,000 or 10,000 rows | | OK | | |
  | `repeat('b',7000)` x 12,000 | | **REFUSED** (33,555,265) | | |

  The uniform 8 KiB refusal comes from the text-encoded `g` gaining a digit. The first batch's widest row
  (8,195 bytes) sized the batch at 4,094 rows. Rows with a 5-digit `g` are 8,197 bytes, and
  4,094 x 8,197 = 33,558,518, which is over the limit. Real variable-length text or JSON whose width trends upward
  (newer rows richer, ordered by id or time) does the same.
  The `skew2` read is about 5,900 x (2 x 8,192 + overhead) + 32 MiB, roughly 130 MB. That is well inside the 192 MB
  budget, and today's code reads it. It is refused only because of the adaptive configuration.

### Verdict: REFUTE

### Change Requests

1. **D2's adaptive-fetch choice is backwards for medium rows. The gate's shapes cannot see this, and the fallback
   never triggers on it.** (D2 "Batch sizing" and "Trade-off stated", D6, tasks 1.2 and 5.1, AC3)
   - **What D2 claims.** D2 says adaptive sizing means "the per-batch refusal mostly stops refusing reads whose rows
     are merely medium-sized". The probes above show the opposite.
     - **Fixed batch.** A fixed batch of 100 (or the fallback's 250) is refused only when a batch averages over
       about 335 KiB (or 134 KiB) per row.
     - **Adaptive batch.** Adaptive fetch packs each batch to `maxResultBuffer / widest-row-so-far`. Once rows exceed
       about 6.7 KiB, any batch whose rows are on average a little wider than the earlier batches' widest row is
       refused. So is any batch of up to 5,000 rows that starts in a narrow region and runs into wide rows (`skew2`).
   - **Why the gate cannot catch it.**
     - Every D6 R shape and B shape has uniform rows well under 6.7 KiB of wire data (R3 is about 1 KiB, R5 about
       2 KiB, B1 about 3 KiB of text).
     - W5 (8 KiB JSON) is expected to be refused anyway.
     - So the 5.1 decision rule ("every R shape admitted") cannot observe the regression.
     - D2's "task 1 confirms no realistic shape (D6) comes near it" is true only because D6 contains no such shape.
     - Task 1.2's proof obligation ("batch sizes follow `maxResultBuffer / largest row`") passes, because that is
       exactly what pgjdbc does. So the fallback ("if adaptive fetch does not behave so") never fires.

   Required:
   - (a) **Add admitted realistic shapes** to D6 with rows above `SqlFetchBufferBytes / SqlFetchRowsMax` and
     non-uniform width, each with a total the budget admits:
     - a growing-width shape, for example about 5,000 rows of 6-12 KiB `jsonb` or `text`, with width rising with
       the `ORDER BY` key;
     - a narrow-then-wide shape, for example the `skew2` table above: 100 rows of 100 B, then 5,900 rows of 8 KiB.

     Add them to the 5.1 rule: admitted AFTER, with an unchanged digest.
   - (b) **Re-choose the batch-sizing mechanism with this measured**, and record the reason. Possible routes:
     - a lower `SqlFetchRowsMax`. Max 1,000 passed both refused cases above, and costs about 26 round trips for
       25,000 narrow rows, about 0.26 s at 10 ms. It still packs to the limit for rows over about 33 KiB, so state
       that threshold;
     - the fixed-size fallback;
     - the reader sizing the next batch itself with headroom (`ResultSet.setFetchSize` between batches, from the
       value lengths it has seen).
   - (c) **Rewrite D2's trade-off paragraph and the 1.2 obligation to match the real behaviour.** State the row-width
     threshold above which batches are packed to the limit, and the "later rows wider than the widest earlier row"
     condition. Make task 1.2 instrument the per-batch counter against the limit for a growing-width shape, not only
     the batch sizes.

### Non-blocking notes

- The design's other claims check out against bytecode:
  - refusal before allocation;
  - SQLSTATE 08S01 and `GT.tr` (D5 already handles message localisation);
  - adaptive fetch needs `maxResultBuffer`;
  - the `maxRows` clamp still applies.
- With adaptive fetch, `SqlFetchRowsMin = 10` means rows over about 3.2 MiB get 10-row batches that can exceed
  32 MiB. The first 100-row batch already refuses such reads, so the trade-off text covers this. Say it explicitly
  when the paragraph is rewritten.
- The adaptive cache is keyed by query text per connection. Its entry is removed when the result set closes, and a
  refused connection is aborted and discarded. Nothing leaks between pooled reads.

### Gate-defect check (CON-160)

No report I read discloses unsound evidence mtimes, and nothing here rests on mtime ordering. The evidence is
bytecode listings, JUL `Execute(limit=...)` traces and pgjdbc's own `Received`/`Current limit` numbers, from probes
in the scratch dir named above.
