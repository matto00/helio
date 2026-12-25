# Measurements: 100 maximum-size deliveries to one source (task 4.7)

2026-12-24, lane database `helio_hel604` (PostgreSQL 18.7, `default_toast_compression = pglz`, autovacuum on, WAL compression
off), backend run by `scripts/e2e-backend.sh lane-start` with a 2 GiB maximum heap (G1) and
`WEBHOOK_INGEST_RATE_LIMIT_PER_MINUTE=1000` for this run only. One sender, one delivery at a time, no pipeline on the source.
The desktop was shared with other lanes. Load script: a throwaway user and source, the token held in memory.

Each body is 2,088,891 bytes (the limit is 2,097,152) holding 10,000 rows `{"id":n,"v":"..."}`. All 100 bodies of a run differ.

- **compressible**: `v` is one short sentence repeated (the live row's `rows` column takes 43,774 bytes, 48 to 1);
- **incompressible**: `v` is random base64 (the column takes all 2,088,891 bytes). Real payloads fall between the two.

## Size of `webhook_payloads` (total, with TOAST and indexes; one live row throughout)

| | compressible | incompressible |
| --- | --- | --- |
| before (after `VACUUM FULL`) | 0.03 MB | 0.11 MB |
| after 100 deliveries | 4.65 MB (run 1), 3.02 MB (run 2) | 216.98 MB |
| after a plain `VACUUM` | 4.69 MB, 3.05 MB | 217.02 MB |
| after 100 more deliveries | 4.81 MB | 221.51 MB |

Of the 217 MB, TOAST is 216.9, indexes 0.07, the heap 0.01. A plain `VACUUM` gives nothing back to the operating system; the
second 100 deliveries reused the freed space (+2%). **So one source sending incompressible maximum bodies as fast as this
(about 7 a second, above the 30 a minute limit) holds about 100 times its live data until autovacuum runs**; autovacuum did
not run within the 15 s incompressible run (it ran twice during the compressible one). Where the size settles under hours of
30 a minute with autovacuum working was not measured.

## WAL written for 100 deliveries

| | compressible | incompressible |
| --- | --- | --- |
| records of this database (`pg_walinspect`) | 4.9 to 5.1 MB | 228.6 MB |
| whole cluster over the same window | 4.9 to 5.1 MB | 229.6 MB |

About 1.1 times the stored bytes. At the default 30 a minute, one source writing incompressible maximum bodies is about 69 MB
of WAL a minute.

## Backend heap (`jstat`, used MiB, sampled every 0.2 s plus `jstat`'s own start)

| | compressible | incompressible |
| --- | --- | --- |
| before (after a full GC) | 108 | 107 to 109 |
| peak sampled | 534 (run 1), 331 (run 2) | 597 (run 1), 306 (run 2) |
| after (after a full GC) | 106 to 107 | 106 |

Nothing is retained. The peak is what G1 had not yet collected, so it differs between runs; about 45 samples per run can miss
a short spike.

## Time per delivery (client side, seconds)

| | min | median | p95 | max |
| --- | --- | --- | --- | --- |
| compressible | 0.098 | 0.133 | 0.175 | 0.399 |
| incompressible | 0.119 | 0.151 | 0.179 | 0.210 |

The rows the run created are under a throwaway user that the script deleted by id (its sources, tokens and payloads go with it).

# Measurements: the parse-back check before the write (2026-12-25)

`WebhookPayloadReader.read` alone, in the test JVM (2 GiB, G1, 12 threads, load about 3 to 5), two runs before the change
and two after. Time is the median of 15 reads after 5 warm-ups. Peak live heap is the largest heap after a forced full GC,
taken every 40 ms during 12 reads, less the value before them (the body already held).

| body (2 MiB) | claim | read, before | read, after | peak live, before | peak live, after |
| --- | --- | --- | --- | --- | --- |
| largest: 10,000 rows of long strings | 12 MB | 115, 123 ms | 146, 145 ms | 5, 7 MB | 8, 8 MB |
| densest: one array of one-digit numbers | 90 MB | 46, 53 ms | 144, 119 ms | 135, 122 MB | 135, 138 MB |

The second parse does not raise the peak, because the first tree is unreachable before it starts and the two are compared by
digest.

## The claim covers what a delivery holds

Before this, the densest body held far more than its claim: its parsed tree is 84 MB (within it), and `compactPrint` then
leaves a cached string on every number (`BigDecimal`'s own cache), bringing the tree to 132 MB while it is still referenced.
The delivery's estimate now adds, per number, 64 bytes and 2 per character (`WebhookNumberHold`): the cached `String`, its
array and padding, the canonical form's growth, and for a long number its `BigInteger`. Text pays nothing. REST reads keep
their own estimate, and no limit or pool size changed.

Peak live heap including the body, MiB, worst of six samples (three per run); the reader's memory did not change:

| shape (2 MiB) | peak | claim before | claim now | now over peak |
| --- | --- | --- | --- | --- |
| densest: 1,048,570 one-digit numbers | 140.7 | 90.5 | 156.5 | 1.11 |
| many keys: 29 one-digit fields a row | 58.8 | 51.7 | 68.8 | 1.17 |
| long numbers: 99 characters each | 13.9 (other samples 11.3 to 14.0) | 10.1 | 15.4 | 1.10 |
| largest strings: 10,000 rows of text | 12.6 (other samples 9.6 to 10.6) | 12.3 | 13.0 | 1.03 (1.23 over the usual sample) |

The dearest body per byte the size limit admits (empty names, one-digit values) is estimated at 196.5 MiB, and the most any
2 MiB body can be is under 320 MiB, against the 384 MiB per-delivery budget, so no body is now refused as too dense that was
admitted before. `WebhookEstimateSpec` pins the estimate against these peaks.

### Rows too wide for a run, and text buffers (2026-12-25)

The width check flattens one row at a time with the engine's `jsRowToRow` and measures it with `JsonTextLength.ofRow`, which
builds no text. Measuring the shapes it brought in showed the estimate under one that was already there: a body that is one long
string is held several times over (decoded, stored, parsed back), at two bytes a character once one is outside Latin-1. So the
claim now adds 6 bytes per body byte. Peak live heap including the body, MiB, worst of six samples, the worst of up to five
runs; samples of the string shapes differ by up to 10 MiB.

| body (2 MiB) | answer | peak | claim before | claim now | run's rows claim |
| --- | --- | --- | --- | --- | --- |
| densest, one row | `422` | 140.3 | 156.5 | 168.5 | - |
| densest, two rows | stored | 138.2 | 156.5 | 168.5 | 254.5 |
| 10,000 rows of text | stored | 13.1 | 13.0 | 24.9 | 21.6 |
| many keys | stored | 59.4 | 68.8 | 80.8 | 107.9 |
| long numbers, one row | `422` | 14.5 | 15.4 | 27.4 | - |
| one string, one row | `422` | 8.0 | 8.5 | 20.5 | - |
| one string of wide characters, under the width | stored | 17.9 | 8.1 | 19.6 | 11.9 |
| the same, sent as an escape | stored | 16.9 | 8.1 | 19.6 | 11.9 |
| wide rows: 500 nested fields under a long name | stored | 52.4 | 60.5 | 72.5 | 93.9 |

The run's rows claim (`preReadClaim` of the stored text) comes from the rows pool of 352 MiB. Per body byte it is dearest for
one-digit values, so about 255 MiB is the most an accepted delivery claims: it always fits the pool.

Now: two densest deliveries are still parsed at once, and 139 ordinary ones (was 188).

### How many deliveries are processed at once (before the text buffers were priced)

A delivery holds a per-owner slot (4) and a body reservation (256 MiB pool; 2 MiB, shrunk to a declared length) while it is
received, and gives both back when its reservation from the 384 MiB parse pool is granted; that one is held until the write
ends. The pools are the instance's, shared with default-limit REST reads; the figures assume nothing else holds them.

| at once | before | now | what binds |
| --- | --- | --- | --- |
| densest 2 MiB deliveries being parsed and stored | 4 | 2 | the parse pool; a third waits (3 s for all waits), then the busy `503` |
| ordinary deliveries (1,000 rows, 125 KB: 1.84 to 2.04 MiB) in the parse pool | 209 | 188 | the parse pool, when each declares its length |
| deliveries sent without a length, being received | 128 | 128 | the body pool (2 MiB each) |
| one account's deliveries being received | 4 | 4 | the per-owner slots |

So the change is felt only by dense deliveries. One densest delivery alone always fits
(`WebhookDensestDeliverySpec`), and a full parse pool answers `503` with `Retry-After` and keeps the earlier rows
(`WebhookIngestCapacitySpec`).
