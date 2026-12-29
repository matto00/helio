# Measurements: D6's bar (task 6.1)

## Result: the planned bar was passed in four cells; the driver ruled the measured cost accepted

Work stopped before the frontend at this point. The driver then ruled `accept-measured-cost` (2026-12-28, the driver's ruling, not the
owner's): no marked rows, and `design.md` D6's table carries corrected limits beside the planned ones. The sections below "Alternative"
were measured after the ruling.

The lock time is within every limit. The write-ahead log (WAL) and the table growth are not.

- **5,000 payloads of two rows**: WAL is passed on every data shape measured (3 to 9 times the limit).
- **Both 2 MiB cases**: WAL and table growth are passed when the row text does not compress (random characters, as ids, hashes or
  encrypted values would be). With ordinary words and numbers they are within the limit.

## Against the bar

Median time of the write transaction (the source row is locked for all of it); WAL and `pg_table_size('webhook_payloads')` (TOAST
included, indexes not) per 100 deliveries, autovacuum off for the table.

| Case                                  | Data                          | Lock, limit / measured   | WAL per 100, limit / measured | Growth per 100, limit / measured |
| ------------------------------------- | ----------------------------- | ------------------------ | ----------------------------- | -------------------------------- |
| one-row payloads, one row replaced    | typical rows (127 B)          | 50 ms / 20 ms            | 5 MiB / 0.6 MiB               | 5 MiB / 0.0 MiB                  |
| ordinary: one payload, one replaced   | typical, 1.91 MiB of text     | 150 ms / 44 ms           | 120 MiB / 59 MiB              | 120 MiB / 55 MiB                 |
|                                       | typical, 1.26 MiB of text     | 150 ms / 25 ms           | 120 MiB / 45 MiB              | 120 MiB / 42 MiB                 |
|                                       | random text, 1.94 MiB         | 150 ms / 66 ms           | 120 MiB / **233 MiB**         | 120 MiB / **217 MiB**            |
| worst: 8 x 2 MiB, one key from each   | everyday words, 15.53 MiB     | 1 s / 343 ms             | 900 MiB / 302 MiB             | 900 MiB / 283 MiB                |
|                                       | random text, 15.53 MiB        | 1 s / 145 ms             | 900 MiB / **1,720 MiB**       | 900 MiB / **1,564 MiB**          |
| 5,000 payloads of two rows            | typical, checkpoint before    | 1 s / 198 ms             | 100 MiB / **701 MiB**         | 100 MiB / 20 MiB                 |
|                                       | typical, no checkpoint before | 1 s / 106 ms             | 100 MiB / **321 MiB**         | 100 MiB / 20 MiB                 |
|                                       | random text                   | 1 s / 184 ms             | 100 MiB / **902 MiB**         | 100 MiB / **275 MiB**            |

For comparison, today's cost (no key) of the same 2 MiB delivery of typical rows: 42 MiB of WAL and 40 MiB of growth per 100.
D6's 87 MiB for HEL-606 came from other data.

## Keyed against unkeyed, no duplicate (one-row payloads, full store)

| Delivery                      | Lock median | p95     | WAL per 100 |
| ----------------------------- | ----------- | ------- | ----------- |
| no key                        | 9.6 ms      | 17.1 ms | 0.4 MiB     |
| key set, row with a new key   | 23.8 ms     | 47.3 ms | 0.7 MiB     |

A delivery of 10,000 rows replacing all 10,000 stored (typical rows): 16 ms median, 50 MiB of WAL per 100.

## Time to set a key on a full store (through the route, three times)

| Store                          | Time            |
| ------------------------------ | --------------- |
| 10,000 one-row payloads        | 506 to 740 ms   |
| one payload of 10,000 rows     | 127 to 160 ms   |
| 8 x 2 MiB                      | 152 to 787 ms   |

## Heap during the write, against the reservation

The reservation is the parse estimate, at least 16 MiB when the source keeps the newest row. Peak live heap above the baseline,
sampled after forced collections while the write ran (the delivery already parsed). It counts anything else the test JVM kept in
that window, and the sample count is small, so read it as approximate.

| Write                         | Peak live    | Reservation                       |
| ----------------------------- | ------------ | --------------------------------- |
| one row of 10,000 payloads    | 1.7 MiB      | 16 MiB                            |
| one row of one large payload  | up to 9 MiB  | 16 MiB                            |
| 8 x 2 MiB rewritten           | **17.5 and 25.2 MiB** | 16 MiB                   |
| 5,000 payloads rewritten      | **28.6 MiB** | 16 MiB (parse estimate 14.1 MiB)  |

**The planned 16 MiB floor was too small for the worst cases.** The table above is the first sampling; the floor is set from the
fuller one below ("The reservation floor").

## The alternative D6 names, and what it would and would not fix

Mark replaced rows and cut a payload only once half its rows are marked, or when a size limit would otherwise drop a live row. This
is reasoning from the numbers above, not a measurement:

- It should fix both 2 MiB cases: an UPDATE that leaves the large text column alone does not write it again.
- It should **not** bring 5,000 two-row payloads under 100 MiB: each delivery still updates 5,000 row versions, whose short text is
  stored in the row itself. That cell (1 MiB of WAL per delivery for 5,000 rewrites) looks unreachable with hashes and marks on the
  payload row.

## The reservation floor: 56 MiB

Measured again, with the baseline taken before the delivery is parsed (so the delivery as the write holds it is counted), more writes
and more samples, and with **one character outside Latin-1** in each payload, which makes the JVM hold the whole text at two bytes a
character. Raw lines: `evidence/measure-4-heap.txt`. MiB of peak live heap; a sampled peak can only be under the true one.

| Write (source keeps the newest)                   | ASCII, median / highest | Outside Latin-1, median / highest | Parse estimate |
| ------------------------------------------------- | ----------------------- | --------------------------------- | -------------- |
| one 2 MiB payload, one key                        | 8.0 / 11.3              | 22.9 / 28.4                       | 0.0            |
| one 2 MiB payload, all 10,000 replaced            | 2.5 / 4.5               | 6.7 / 7.2                         | 24.0           |
| 8 x 2 MiB, one key each                           | 15.5 / 17.4             | 30.4 / **38.5**                   | 0.1            |
| 8 x 2 MiB, a 2 MiB delivery with a key from each  | 15.1 / 16.6             | 30.4 / 37.7                       | 19.7           |
| 5,000 payloads of two rows, one key from each     | 30.7 / 35.8             | 26.2 / 27.4                       | 12.5           |

**Floor: 56 MiB** = 1.25 x 38.5 (48.1), rounded up to a multiple of 8. The margin over the highest peak seen is 1.45 times.

**On one 3 GB instance** the heap is 1,536 MiB (`MaxRAMPercentage=50`) and the parse pool 384 MiB (25% of it). `floor(384 / 56)` = **6**
deliveries to keep-newest sources can be held at once, 336 MiB, leaving 48 MiB of the pool for other reads in that moment and, as
before, 1,152 MiB of heap outside the pool. The seventh waits up to 3 seconds and is then answered `503` with `Retry-After`
(`WebhookDedupeCapacitySpec`). A delivery whose own parse estimate is over 56 MiB reserves that instead.

## A source without a key, and one that keeps the first row, pay none of this

Before (`556bfecd2`, a detached worktree) against after, the same harness and data, two alternating runs each, three series of 100
single-row deliveries per store. Raw lines: `evidence/measure-5-before-after.txt`. Second runs shown; lock is the range of the three
medians.

| Store, no key                 | Code   | Lock median     | WAL per 100    | Growth per 100  | Reserved at the write |
| ----------------------------- | ------ | --------------- | -------------- | --------------- | --------------------- |
| 10,000 one-row payloads       | before | 9.4 to 9.7 ms   | 0.38 to 0.41 MiB | 0.02 to 0.03 MiB | 4,975 bytes           |
|                               | after  | 9.2 to 9.7 ms   | 0.38 to 0.39 MiB | 0.02 to 0.03 MiB | 4,975 bytes           |
| one payload of 10,000 rows    | before | 2.4 to 4.4 ms   | 0.38 to 0.41 MiB | 0.03 MiB        | 6,076 bytes           |
|                               | after  | 1.7 to 5.1 ms   | 0.37 to 0.43 MiB | 0.03 MiB        | 6,076 bytes           |

In the first runs the after-code read 10.7 to 14.9 ms on the one-row store against 8.7 to 9.1 before; a jest run of mine overlapped it,
and the second pair shows no difference.

**Keep the first row** (after-code only; `evidence/measure-6-keyed.txt`): the reservation at the write is the default one (4,965 and
6,066 bytes for these slightly shorter bodies), and over 100 deliveries of one new and one known row **0 stored payloads had their text
or hashes changed** (of 10,000, and of 302). `WebhookDedupeCapacitySpec` pins both (row versions unchanged; same reservation as no key).

**The check time a keyed source pays** (new rows, no duplicate, lock median):

| Store                      | no key        | keep first    | keep last     |
| -------------------------- | ------------- | ------------- | ------------- |
| 10,000 one-row payloads    | 9 ms          | 15 to 18 ms   | 17 ms         |
| one payload of 10,000 rows | 2 to 5 ms     | 2 to 3 ms     | 3 ms          |

## How it was measured

2026-12-28, a hand-run harness, not committed (copies: `.concertino/scratch/HEL-609/measure/DedupeMeasure*.scala`). Raw lines:
`evidence/measure-1-random.txt`, `-2-typical.txt`, `-3-full-size.txt`.

- **One CPU**: `taskset -c 11` on sbt, so the forked test JVM and the embedded PostgreSQL shared that one core. Ryzen 5 7600X,
  shared desktop (load about 3), so times are indicative.
- **Memory**: `taskset` and a heap limit, not a container. Test JVM heap **2 GiB** (the lane's limit), below the 3 GB D6 names.
- The app's row-level security roles, the real parse outside the lock and the real write inside it, the default cap. The time is that
  of `storeWebhookDelivery`.
- WAL: difference of `pg_current_wal_insert_lsn()`, one `CHECKPOINT` before each series (so it includes full page images). For the
  5,000-payload case the store is restored from a copy before each of 5 deliveries and the figure is scaled to 100.
- The first run's first case failed (a key set under the heap sampler passed the test fixture's 30 s wait); the second run repeats
  it. The first run's heap samples included the parse and are not used.
- Not reached: 8 x 2 MiB of many-field rows. The 128 MiB read-memory limit drops payloads first (two were left).
