# Measurements (tasks 4.5 and 4.6)

Taken on 2026-12-26 on the desktop (Ryzen 5 7600X, 12 threads), Java 21.0.13, G1, forked test JVM `-Xmx2g`, at `nice -n 19`,
by a temporary spec that is not committed.

## Verification time at 2 MiB

One HMAC-SHA256 over 2 MiB and the constant-time compare, 200 runs after 200 warm-up runs: median 0.84 to 1.01 ms, p95
1.04 ms, max 1.08 ms (two runs). The design estimated about 5 ms.

## Heap with the unverified pool full

Bodies of 2 MiB less one byte, each sent in one-byte chunks through the real reader and left stalled, until the pool
refused.

| | bodies held | pool reserved | heap growth |
| --- | --- | --- | --- |
| Arrays charged their length (first implementation) | 15 | 30.00 MiB | 45.7 MiB |
| Arrays charged the heap they take (shipped) | 10 | 30.00 MiB | 30.6 MiB |
| One such body appended chunk to chunk (the old reader) | 1 | n/a | 105.3 MiB |

The first row broke the 32 MiB bound. Cause, confirmed with plain `new Array[Byte]` probes (16 of each size): with 1 MiB
G1 regions an array of half a region or more gets whole regions of its own, and the header pushes a power-of-two array
past a boundary.

| Array bytes (16 arrays) | requested | heap growth |
| --- | --- | --- |
| 2,097,152 | 32 MiB | 48 MiB |
| 2,097,088 | 32 MiB | 32 MiB |
| 1,048,576 | 16 MiB | 32 MiB |
| 524,288 | 8 MiB | 16 MiB |
| 262,144 | 4 MiB | 4 MiB |

The production heap (`-Xmx1536m`) gets the same 1 MiB regions. `FlatBuffer.heapBytes` now charges a large array its
whole regions, so the 32 MiB pool holds 10 bodies of 2 MiB (not 16), and one body peaks at 5 MiB of reservation while it
grows (not 3). On a heap with larger regions the rounding would differ.

Outside the pool, as before this change: what Pekko holds before the route sees it (at most one chunk of 2,049 KiB per
connection).

## How long a 20 KiB signed delivery holds its network slot (task 5.4)

A 19,901-byte GitHub delivery to a real bound server on loopback, embedded Postgres, 4 sources, timed from the slot being
taken to its release at verification, after 300 warm-up deliveries. Load average was about 5 to 7 (other lanes running).

| | slot held |
| --- | --- |
| One at a time, 500 deliveries | median 0.74 ms, p95 1.03 ms, max 2.53 ms |
| 4 at a time, 2,000 deliveries (997/s achieved) | mean 0.74 ms |

Four slots held for 0.74 ms each allow about 5,400 deliveries a second from one network. The signed budget is 100 a
second (6,000 a minute), so on this measurement the slots are far from the first limit.

This is a floor, not the production figure. The slot is held while the body arrives and across one lookup and the flag
read, and neither a real sender's upload time nor the database's network latency is in it. The limit is 4 divided by the
time held: at 10 ms it is 400 a second, at 40 ms it is 100 a second (the budget), at 100 ms it is 40 a second.

## What verified deliveries of one owner can hold while they wait (design D4a)

The cap is 8 MiB of the 32, counted in the heap the arrays take: 128 bodies up to 64 KiB (each keeps the 64 KiB it
reserved, though it is copied to an array of its own size), 4 bodies of 1.5 MB (copied, charged 2 MiB each), or 2 bodies
over about 1.75 MiB (kept in the 2 MiB array, charged 3 MiB each).

## Time of the `401` by target (evaluation 1, change request 1)

One wrongly signed body of 2,097,000 bytes to the running dev server, 400 requests per target interleaved in random order
after 400 warm-up requests, same script before and after. Load average about 3 to 4.

| Target | before: p10 / median / p90 (ms) | after: p10 / median / p90 (ms) |
| --- | --- | --- |
| existing GitHub source | 1.886 / 2.322 / 3.136 | 2.190 / 2.578 / 3.787 |
| unknown id | 0.988 / 1.278 / 2.403 | 2.143 / 2.546 / 3.461 |
| Stripe source, GitHub header | 0.993 / 1.308 / 2.142 | 2.182 / 2.564 / 3.589 |
| token source | 0.970 / 1.263 / 2.195 | 2.157 / 2.559 / 3.413 |

Before, only a source with a secret got the HMAC (a median gap of about 1 ms). After, the four medians are within
0.04 ms of each other. What still differs is the lookup itself (rows joined or none) and the decode of a found row, which
this measurement does not separate from noise. `WebhookSignedWorkSpec` guards the work by counting it, not by time.

## Columns of the documented example bodies (limit 1,000)

Each was delivered signed, previewed and run (`WebhookSignedStatusRowsSpec`). One row in every case (the documented
"List commits" example has one commit).

| Fixture | Row path | Columns |
| --- | --- | --- |
| `github-example-delivery.json` | none | 9 |
| `github-issue-full.json` | none | 115 |
| `github-issue-full.json` | `issue` | 96 |
| `github-push-commits.json` | none | 2 |
| `github-push-commits.json` | `commits` | 58 |
| `stripe-event.body` | none | 35 |
| `stripe-event.body` | `data.object` | 26 |
