# Measurements (HEL-1961)

Method: `DefaultReadHeapSpec` (new), same method as HEL-1012's `LargeReadHeapSpec`: strict body, decoded `String`, parsed AST and
extracted rows all live; background sampler after GC during the parse; reading = max sample minus a double-GC baseline taken before the
body was built, MB (1 MB = 1,048,576 B). Flags: `nice -n 19 sbt -J-Xmx3g`, forked test JVM `-Xmx3g` (repo local default), one measurement
JVM at a time, one repeat. Readings are absolute MB, compared against the modelled prod heap of 1,536 MB (2 GiB x 75%).
Reports: `.concertino/runs/HEL-1961/evidence/before-default-read-heap.txt` (before any production change) and `after-default-read-heap.txt`
(through the production estimate and the production 384 MB parse pool). The baseline on main (`baseline-heap-main.txt`) is reproduced
within 0.3 MB (S5a 216.9, S5b 326.9).

## 1.1 / 1.2 Per-shape readings, before; stop rules

| Shape (all <= 8 MiB) | bytes | values | keys | scan ms | reading MB (before) |
| --- | ---: | ---: | ---: | ---: | ---: |
| S5a tiny objects | 8,388,609 | 2,097,153 | 1,048,576 | 9.2 | 216.9 |
| S5b one-digit numbers | 8,388,609 | 4,194,305 | 0 | 11.9 | 326.9 |
| S5d 4-field objects | 8,388,615 | 1,613,196 | 1,290,556 | 9.3 | 228.5 |
| S5e 10-field objects | 8,388,663 | 1,488,312 | 1,353,010 | 9.4 | 231.5 |
| S5f short strings | 8,388,609 | 2,097,153 | 0 | 7.6 | 157.5 |
| S5g nested arrays | 8,388,609 | 4,194,305 | 0 | 16.1 | 285.8 |
| S1 Sleeper single doc | 8,388,901 | 135,514 | 116,154 | 7.6 | 43.1 |
| S2 flat objects (25,000) | 8,300,001 | 250,001 | 225,000 | 7.8 | 54.8 |
| S3 paged, 8 MiB pages (worst per-page increment) | 8,388,608 | 135,514 | 116,154 | 8.1 | 43.2 |
| R1 paged list envelope | 8,389,073 | 176,173 | 151,005 | 8.9 | 47.7 |
| R2 nested orders | 8,388,637 | 630,491 | 540,420 | 12.2 | 95.6 |
| R3 40-field wide rows | 8,388,951 | 686,833 | 670,080 | 14.3 | 95.5 |
| R4 time-series pairs | 8,388,612 | 1,006,634 | 1 | 20.8 | 90.8 |
| R5 long-text records | 8,392,513 | 8,209 | 6,156 | 9.8 | 29.3 |
| X1 one object, 708,310 distinct short keys | 8,388,611 | 708,311 | 708,310 | 10.2 | 128.3 |
| X2 one 8 MiB string | 8,388,608 | 2 | 0 | 7.2 | 30.0 |

**D2 stop rule** (scan over 50 ms on an 8 MiB body): not tripped; the slowest scan is 20.8 ms (R4, the one-value-per-2-bytes shape), most 5-12 ms.
**D3 stop rule** (any shape <= 8 MiB reading over 384 MB): not tripped; the highest reading is S5b at 326.9 MB.

## 1.3 Fit (upper bound, minimal at the densest body)

`E = 82 B x values + 82 B x keys + 4.25 B x body bytes`, a linear program over the 16 shapes (E >= 1.10 x reading each, minimise E at S5b@8 MiB;
exact optimum 81.4 / 82.0 / 4.25, the value coefficient rounded up to 82). Constants: `SourceReadLimits` (`estimateParseBytes`).

| Shape | reading MB | E MB | E / reading |
| --- | ---: | ---: | ---: |
| S5a | 216.9 | 280.0 | 1.29 |
| S5b | 327.0 | 362.0 | 1.11 |
| S5d | 228.5 | 261.1 | 1.14 |
| S5e | 231.4 | 256.2 | 1.11 |
| S5f | 157.5 | 198.0 | 1.26 |
| S5g | 285.5 | 362.0 | 1.27 |
| S1 | 43.1 | 53.7 | 1.25 |
| S2 | 54.9 | 70.8 | 1.29 |
| S3 (per page) | 43.2 | 53.7 | 1.24 |
| R1 | 47.7 | 59.6 | 1.25 |
| R2 | 95.5 | 125.6 | 1.32 |
| R3 | 95.3 | 140.1 | 1.47 |
| R4 | 90.8 | 112.7 | 1.24 |
| R5 | 29.3 | 35.1 | 1.20 |
| X1 | 128.2 | 144.8 | 1.13 |
| X2 | 30.0 | 34.0 | 1.13 |

`DefaultReadHeapSpec` asserts, on every run, E >= 1.10 x reading, E <= 384 MB, reading <= 384 MB, scan <= 50 ms, and that an empty 384 MB
parse pool admits E.

**Extremes of an 8 MiB body.** E is linear in (values, keys, bytes). A valid JSON value needs at least 2 bytes (`1,` or `[]`), so values <= bytes/2
and E per byte is highest for one-digit numbers: 82/2 + 4.25 = 45.25 B per byte, 362.0 MB at 8 MiB (S5b, S5g, measured above, reading 327 MB). A
key plus its value needs at least 6 bytes (`"a":1,`): (82+82)/6 + 4.25 = 31.6 B per byte (280 MB, S5a is 8 bytes per pair). One object with many
distinct short keys (X1, 708,310 keys, `JsObject` map) measured 128.2 MB, E 144.8. Maximum bytes: one string (X2) 30.0 MB. The largest E over
every body <= 8 MiB is therefore 362.0 MB, under 384; D3 is not tripped by an extreme either. (Unbalanced `[[[[...` is 1 value per byte, E 652 MB:
it is refused, and it cannot be parsed anyway.)

## 1.4 Default-limit paths that parse a 2xx REST body

| Path | Entry | Reserves | Raw `JsValue` to caller | Surfaces a limit message as |
| --- | --- | --- | --- | --- |
| Run, unpaged, retries | `fetch(config, maxRows, ctx)` -> `fetchWithRetry` -> `RestRetrier` | yes, per attempt | no (rows extracted inside) | engine `SourceReadLimitException`: `Source "x": <msg>` |
| Run, paged (page 1, 2+, HEL-1901 probe) | `fetchPaged` -> `RestPagedFetch` | yes, per page and probe | no | `Source "x": Page n: <msg>` (page prefix recognised since D4d) |
| Sample route / dry run | engine through `fetch` | yes | no | sample: 422 via `SourceReadLimitException`; dry run: `UnprocessableEntity(limit.getMessage)` |
| Preview (`SourceService.previewRest`) | `fetchExtract` | yes | no (head extracted inside the scope) | `BadGateway(Source "x": <msg>)` (named via `forSource` since cycle 2; single page) |
| Create / infer with a connector | `inferSchema`, `inferSchemaForConnector`, `inferSchemaForResolvedConnector` | yes | no | `BadGateway(<msg>)`; create envelope `fetchError` |
| Bare-URL infer (ephemeral) | `inferSchemaEphemeral(config, caller)` | yes, principal = caller | no | `BadGateway(<msg>)`, **no source name** |
| Raw `fetch(config, ctx)` / `fetchEphemeral` | public, no production caller found | yes, released when its future completes | yes (caller's use of the AST is outside the pool) | n/a |
| Test connection (`issueTest`, `testConnectionEphemeral`) | never parses | no | n/a | n/a |
| `fetchOverride` test seam | no request | no | n/a | n/a |

Callers of raw `JsValue`: none in production code (grep of `connector.fetch(`, `fetchEphemeral` found only the engine's row-capped `fetch` and internal
use), so no caller needed moving onto an extract-inside-scope call. `previewRest` already used `fetchExtract`.

## 4.1 After (production estimate and pool path), D6 statement

Every shape above is admitted (E <= 362.0 MB <= 384 MB; each acquired from an empty 384 MB parse pool): `after-default-read-heap.txt`. The
refusal path is the backstop for a body denser than any measured or a raised `max-to-strict-bytes`.

Per-instance bound for default-limit REST reads (the AC2 statement): body pool 256 MB + parse pool 384 MB = **640 MB** (42% of 1,536 MB); with the
opt-in permit's 122 MB and draft preview's 192 MB, 954 MB (62%). At most 32 default-limit requests in flight per instance (256 MB / 8 MiB), at most 4
per connector owner. Not bounded here and named: the run walk's 192 MB (`RunLimits`) is per run; the rows a read keeps after its page is released (S3:
89.8 MB post-release at 25,000 rows) are the read's result and scale with concurrent reads, as for SQL and CSV.

## 5.3 Specs with an unawaited log on a gate or pool

`grep -rn "onComplete" src/test | grep -iE "log|add|record|RELEASED|permit|gate|pool"` finds only the one fixed here. `RowCapReadPathsSpec.holding` had the
same shape (a permit held through `recordingGate.withPermit(...)` and never awaited after `held.success`), so its `RELEASED` could land in the next
test's log; fixed in the same file. `RowCapCreateAndSampleSpec.scala:75` holds a plain `LargeReadGate` the same way but records nothing in a log, so
it cannot leak an entry (reported, not changed). The new pool specs await every acquisition and release.
