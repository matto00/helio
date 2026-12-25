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
digest. The claim is unchanged.

**The densest body already held more than its claim before this change.** Its parsed tree is 84 MB (within the claim), and
`compactPrint` then leaves a cached string on every number (`BigDecimal`'s own cache), bringing the tree to 132 MB while
it is still referenced. So the claim under-counts that shape by about 1.5 times. Not changed here.
