# Measurements: D6 (task 4.1)

2026-12-31. A throwaway spec, not committed, run on `af938f131` (a detached worktree, since removed) and on `d66b03c4e`, five runs each,
alternating. Raw output of runs 2 and 5: `evidence/measure-{before,after}-{2,5}.txt`. Runs 1, 3 and 4 are in the lane's scratch folder only.
Ryzen 5 7600X, shared desktop with other lanes, load 6 to 8, test JVM heap 2 GiB, embedded PostgreSQL. Times are indicative.

Each store is seeded by SQL with random text and then keyed through the route, key `last`. Each delivery repeats one stored row's `id`
(for the 8-payload store, one from each payload). "All seen" is the key `shop,id`; "unseen" is `shpo,id`, a column no row has. After 5
warm-up deliveries, 40 are measured: the median time of `storeWebhookDelivery` (the transaction that holds the source lock) and the
write-ahead log (WAL), scaled to 100 deliveries.

## Lock time, median of each run, range over five runs (ms)

| Store | Key | Before | After |
| --- | --- | --- | --- |
| 10,000 one-row payloads | all seen | 19.7 to 24.0 | 19.6 to 23.6 |
| | unseen | 17.4 to 21.2 | 10.3 to 15.2 |
| one payload of 10,000 rows, about 2 MiB | all seen | 40.2 to 44.0 | 42.2 to 46.9 |
| | unseen | 38.3 to 41.5 | 1.9 to 2.5 |
| 8 payloads, 14 MiB | all seen | 134.9 to 158.0 | 149.7 to 162.4 |
| | unseen | 123.1 to 157.6 | 1.9 to 2.6 |

With all columns seen, the after runs average about 2 ms (one payload) and 8 ms (8 payloads) higher. The ranges overlap, the before runs
alone span 23 ms for 8 payloads, and the change adds no statement under the lock (the state is read once, as before, only earlier). I
read it as noise, but these runs cannot rule out a difference of a few percent.

## WAL per 100 deliveries (MiB)

| Store | Key | Before | After |
| --- | --- | --- | --- |
| 10,000 one-row payloads | all seen | 0.7 to 0.8 | 0.7 to 0.8 |
| | unseen | 0.8 to 0.9 | 0.8 to 0.9 |
| one payload | all seen | 220.9 | 220.9 to 221.0 |
| | unseen | 220.9 to 221.1 | 0.8 to 0.9 |
| 8 payloads | all seen | 1,595.5 to 1,599.9 | 1,595.6 to 1,599.9 |
| | unseen | 1,596.3 to 1,596.8 | 2.2 to 2.3 |

About 16 MiB per small delivery for the 8-payload store, before and after: HEL-2315's worst case is unchanged once every column has been
seen, and does not happen while one has not.

## The status answer

The repository read alone, median of 100 calls, runs 4 and 5 (ms):

| Store | Before | After |
| --- | --- | --- |
| 10,000 one-row payloads | 2.48 to 2.74 | 2.58 to 3.37 |
| one payload | 0.29 to 0.32 | 0.30 to 0.46 |
| 8 payloads | 0.28 to 0.38 | 0.35 to 0.43 |

The added join and field cost about 0.1 ms. The whole route, median of 9 calls, was 46 to 78 ms before and 51 to 95 ms after over all
stores and runs; that spread is far larger than the read and is not explained by it.

Setting the key on a full store (through the route, once per run and store) took 75 to 509 ms before and 76 to 574 ms after.

## "Keep the first row"

The owner added it after these runs. It was not measured: with a column unseen it now takes the same path as `last` above, and it did
not rewrite stored payloads before or after, so the rule only makes `first` do less.

## Limits

- The unseen 8-payload store grows while it is measured (9,600 to 9,960 rows) and does not reach the cap, so no trim is in that number.
  The other two stores are at 10,000 rows and trim on every added row.
- Heap was not measured. While a column is unseen neither hashes nor payload texts are read back, and otherwise nothing more is held.
