# Measurements (task 1.2)

Harness: `backend/src/test/scala/com/helio/domain/engine/SchemaPeakMeasure.scala` (a main object, not run by `testFull`).
Raw output, verbatim: `.concertino/scratch/HEL-2215/peak-batch2.txt` and `peak-batch2.sbt.log` (main checkout), copied to
`red-evidence/stage4-peak-measurements.txt` and `.sbt.log`. One JVM, `-Xmx3g`, 12 CPUs, Java 21.0.13.

Method: a sampler thread runs `System.gc()` repeatedly for the whole stage (then sleeps twice as long as the collection took) and keeps the
highest live heap it saw; a full collection leaves exactly the live set, so a transient inside `fieldsOver` is caught whenever a sample lands on
it. Every figure is that maximum minus the live heap before the stage (the parsed reply belongs to the read's parse reservation). `held`
and `dry` are the best of 2-3 runs. `save` is the live set at the end of the AST + `compactPrint` String + UTF-8 bytes stage, which only
allocates, so its end IS its peak (a sampler cannot catch a 100 ms stage). Sampling can only UNDER-state a transient, so the fits below are
floors, never ceilings. The 4,000-character key over 4,250 fields of HEL-2205 is now refused by the nested-name limit (4 Mi repeated
characters), so the long CJK nested shape is 4,000 characters over 1,000 fields (the most the read still accepts).

## Raw (MiB)

| shape | columns | columnNameChars | held peak | held at rest | dry-run peak | save extra |
| -- | -- | -- | -- | -- | -- | -- |
| flat 4-char 100k | 100,000 | 400,000 | 27.4 | 12.7 | 18.9 | 16.1 |
| flat 4-char 400k | 400,000 | 1,600,000 | 102.5 | 50.6 | 71.9 | 60.3 |
| flat 4-char 700k | 700,000 | 2,800,000 | 124.7 | 89.0 | 124.1 | 104.5 |
| nested 100k (59-char parent) | 100,000 | 6,400,000 | 66.4 | 51.8 | 67.8 | 42.1 |
| nested 197k (80-char parent) | 197,000 | 16,745,000 | 154.4 | 126.1 | 151.0 | 97.9 |
| CJK nested (4,000 over 1,000) | 1,000 | 4,005,000 | 13.4 | 15.6 | 13.9 | 20.1 |
| CJK top-level 600 x 4,000 | 600 | 2,400,000 | 4.5 | 4.6 | 0.6 | 14.0 |
| CJK top-level 3,000 x 800 | 3,000 | 2,400,000 | 5.8 | 5.0 | 4.1 | 14.2 |
| Sleeper | 656,710 | 10,721,855 | 138.2 | 128.2 | 160.9 | 109.0 |

(At rest, Sleeper's 128.2 MiB equals the planning figure; its save extra 109.0 equals the planning 108.9.)

## Fits, A x columns(M) + B x columnNameChars(M), each >= 1.10 x the measured figure (MiB per million)

| charge | A | B | Sleeper | binding shapes |
| -- | -- | -- | -- | -- |
| at rest (schema + written vector, what is held until the bytes are written) | 111.2 | 7.2 | 150.2 (>= 141.0 needed) | flat 100k/400k/700k, nested 100k, Sleeper |
| save extra (AST + String + bytes) | 150.6 | 6.6 | 169.7 (>= 119.9 needed) | flat 100k, CJK top-level |
| dry-run phase peak (infer + view) | 172 | 9.0 | 209.5 (>= 177.0 needed) | flat 100k, nested 100k |
| held covering the transient (held peak, one charge) | 251 | 7.7 | 247 (>= 177.0 needed) | flat 100k/400k, nested 100k |

## Stop points

- C1, columns: Sleeper 656,710 <= 750,000. Sleeper's held-charge estimate (247 MiB, or 150.2 MiB at rest) is under the 352 MiB pool.
- C4 TRIPS under D2 as written. D2 makes `heldBytes` cover the transient inside `fieldsOver` and charges it until the response is
  written. The flat 4-char shape has a transient of about 2.1 x its at-rest size (27.4 vs 12.7 MiB at 100k columns) and forces a single
  linear fit to 251/7.7, which prices Sleeper at 247 MiB although its own peak is 161 MiB. 247 + the in-request run's 128.2 MiB rows =
  375 MiB > 352 MiB (without the 1.10 margin on the rows): a Sleeper apply would be refused on an EMPTY pool.
- Fits that do hold: charge the transient as a phase sub-charge (the dry-run fit, 209.5 MiB for Sleeper, released once `fieldsOver`
  returns, like D3b) and let `heldBytes` be the at-rest fit (150.2 MiB). Stage sums for a Sleeper apply: dry-run phase 209.5; write phase
  transient 209.5 then settled; save stage 150.2 + 169.7 = 319.9; after save + run rows 150.2 + 128.2 = 278.4. All <= 352.
- Task 1.3 (run/preview at the ticket's concurrency) is not measured yet.

## Correction to the build fit (executor, while writing `SchemaChargeEstimateSpec`)

The "dry-run phase peak" fit above (172/9.0, Sleeper 209.5) was fitted to the dry-run column only. The HELD run of the same inference shows a
higher transient in three shapes (flat 100k 27.4 vs 18.9 MiB; flat 400k 102.5 vs 71.9; nested 197k 154.4 vs 151.0). C2 says the charge covers
the PEAK, so `buildBytes` is fitted to the larger of the two columns. Refit: A = 271.4, B = 7.4 per million (Sleeper 257.5 MiB), built in
code as 286 bytes per column + 8 bytes per character + 1 MiB (Sleeper 261 MiB). Held at rest: 117 / 8 / 1 MiB (Sleeper 155 MiB). Save extra:
158 / 7 / 1 MiB (Sleeper 170.5 MiB). The spec pins all three against every row of the raw table at 1.10x.

Sleeper apply stages with the code constants (MiB): dry run 261; write-phase build 261 then 155; save stage 155 + 170.5 = 325.5; after save with
the run's rows 155 + 141 = 296. All under 352. Cost named in the PR: a request holding one Sleeper schema that builds a second wide root needs
155 + 261 = 416 MiB and is refused busy.

## Stage 0: mutation on `SchemaChargeEstimateSpec`

`heldBytes`' per-column coefficient lowered 117 -> 90: the spec FAILS (`flat100k held: 1.3248576E7 was not greater than or equal to
1.464860672E7`, 2 of 3 tests pass). Reverted; `git diff` clean. Raw output: `red-evidence/stage0-estimate-mutation.runner.txt`.

## Task 1.3: run/preview path at the ticket's concurrency (C1 not tripped)

Harness `SchemaRunPathHeapSpec` (env-gated; shares reply texts with the task 1.1 harness through `SchemaHeapReplies`): each worker calls the REAL
`RestApiConnectorDriver.fetch` (rows unit on the shared 352 MB pool, claim, `RestRowEstimate` charge) with the wide reply parsed inside the fetch
override (so the parse tree is live while the driver selects and charges rows; the read's parse reservation is NOT applied, which can only
over-state memory). `-Xmx1536m`, 256 MiB other live data, 12 CPUs, Java 21.0.13, `maxRows = 10` (a preview; a run reads the same single wide row).

| case | workers | completed | refused | OutOfMemoryError |
| -- | -- | -- | -- | -- |
| flat 930,000 fields | 3 | 3 | 0 | 0 |
| flat 930,000 fields | 4 | 4 | 0 | 0 |
| nested 100,000 fields | 16 | 16 | 0 | 0 |
| nested 197,000 fields | 4 | 4 | 0 | 0 |

Raw: `red-evidence/task13-run-path-*.evidence.txt` and `.runner.txt`. The run/preview path keeps the reply's rows, not a column list, and does not
build `fieldsOver`, so it was never exposed to the failing cases; no change is needed there.

## Task 4.3 and ruling b1c80b: parse + count live set, and the four real-path cases

Harness `SchemaParseCountMeasure` (a main object): `-Xmx3g`, 12 CPUs, Java 21.0.13; live set = highest back-to-back-GC sample minus the live heap before
the body was built (body, decoded text, tree, then the tree and the `detectColumns` pass). Raw: `red-evidence/b1c80b-measure-a-textheld-inflated.txt`
(first run: held the reply text in a local, every shape ~10 MiB high, superseded), `-measure-b-old-estimate.txt` (old estimate), `-measure-c-new-estimate.txt`
(new estimate, adds the widest-object key count). The count transient is sampled, so a run can miss it (nested197k, flat700k read low in run c): the figure
used is the larger of runs b and c. Table in `design.md` D9.

Real-path 4.3 (`SchemaReplyFixedHeapSpec`, through `RestRequestIssuer.issuePage`, production `DefaultReadPools.shared`, `-Xmx1536m`, 256 MiB other data,
ONE shared rows pool and slot table; the first harness built a pool per worker, see D9):

| case | old estimate (2 runs each) | new estimate |
| -- | -- | -- |
| flat3 | 0 completed, 3 refused, 0 OOM (both) | 0 completed, 3 refused, 0 OOM |
| flat4 | 0 completed, 4 refused, 0 OOM (both) | 0 completed, 4 refused, 0 OOM |
| nested197k4 | 1 completed, 3 refused, 0 OOM (both) | 1 completed, 3 refused, 0 OOM |
| nested100k16 | 4 completed, 12 refused, 0 OOM (both) | 4 completed, 12 refused, 0 OOM |

Raw: `red-evidence/b1c80b-oldestimate-sharedpool-*`, `b1c80b-green-sharedpool-*`. With the per-worker-pool harness (red-evidence/b1c80b-red-realpath-*): OOM on
nested100k16 at the old estimate (every run, three runs on record) and again at the new estimate (5 of 5 runs, scratch `b1-nd*`, not committed); 10 of 10 runs
at the new estimate (and 2 of 2 at the old) pass once the pool is shared.

## D9 round 2: disjoint-key rows (security review finding on D9, MEDIUM)

Claim: the width term prices the widest SINGLE object, but `detectColumns` holds one entry per DISTINCT key among all the rows of a level. Verified:
`classify` builds the whole level's `entries` map (one `LevelEntry` + `ArrayBuffer` per distinct key, over every row) BEFORE the first `hashes.add`, so the
750,000-column cap refuses only after the live set has grown (27,000 rows x 28 keys: refused, with 217.7 MiB live). The parse reservation is held until the
read's future completes (after inference), so it covers the count. Reachable on a default-limit page: an 8 MiB body holds up to ~900,000 distinct short keys.

Method as D9 (`SchemaParseCountMeasure`, shapes `dj<rows>x<keys>`, every row's keys different, every row read; `-Xmx3g`). Raw: before `red-evidence/d9r2-measure-a-before-fix.txt`,
after `red-evidence/d9r2-measure-b-after-fix.txt`; spec red `d9r2-estimate-spec-red.txt`, green `-green.txt`, mutation `-mutation-widest-object-only.txt`.

| shape | columns | live (MiB) | old D9 estimate | new estimate | new / live |
| -- | -- | -- | -- | -- | -- |
| 25,000 x 28 | 700,000 | 186.2 | 137.0 (0.74x) | 297.1 | 1.60 |
| 26,000 x 28 | 728,000 | 213.6 | 142.5 (0.67x) | 309.0 | 1.45 |
| 27,000 x 28 (over the cap, refused after the build) | 756,000 | 217.7 | 148.0 (0.70x) | 320.9 | 1.47 |
| 25,000 x 30 | 750,000 | 205.2 | 146.6 (0.72x) | 318.2 | 1.55 |
| 100,000 x 9 (8 MiB) | 900,000 | 308.6 | 182.0 (0.59x) | 387.9 (over the 384 MiB budget: refused too dense, was refused by the cap) | 1.26 |

Route (i) as suggested (total key count at one depth, capped at 750,000) was rejected: it counts S5a's one million rows of key `a` as 1,048,576 keys and prices
it 280 -> 452 MiB, over the 384 MiB budget, newly refusing an ordinary reply. The route taken counts DISTINCT keys per depth instead: `JsonValueScan.scanWide` hashes each
key with its depth into a fixed 1 MiB bit set (O(1), whatever the body), counts the new bits per depth, and corrects the largest depth count for collisions (linear counting);
`width = max(widest single object, distinct keys at the widest depth)`, priced at the same 240 B per key. Measured count 699,518 of 700,000, 727,480 of 728,000, 749,505 of 750,000 (-0.1%, inside the 1.10x margin).

Ordinary replies, estimate before and after (MiB, `red-evidence/d9r2-measure-b-after-fix.txt`): S5a 280.0 -> 280.0, S5b 362.0 -> 362.0, S5d 261.1 -> 261.1, S5e 256.2 -> 256.2, S5g 362.0 -> 362.0,
S1 53.7 -> 53.7, S2 70.5 -> 70.5, R1 59.6 -> 59.6, R2 125.6 -> 125.6, R3 140.1 -> 140.1, R4 112.7 -> 112.7, Sleeper 169.3 -> 169.3. Wide single objects keep their D9 estimate (nested100k 42.2,
nested197k 83.1, flat100k 42.2, flat700k 295.2, flat930k 392.2, X1 307.0). Nothing is newly refused.

Real path (`SchemaReplyFixedHeapSpec`, `RestRequestIssuer.issuePage`, -Xmx1536m, 256 MiB other data, one shared pool, 16 workers, raw `red-evidence/d9r2-{before,after}-realpath-*`):

| case | before | after |
| -- | -- | -- |
| 25,000 x 28 | 2 completed, 14 refused busy, 0 OOM | 16 completed, 0 refused, 0 OOM |
| 26,000 x 28 | 3 completed, 13 refused, 0 OOM | 16 completed, 0 refused, 0 OOM |
| 27,000 x 28 | 16 refused (column cap), 0 OOM | 16 refused (column cap), 0 OOM |
| flat3 / flat4 | n/a | 0 completed, 3 / 4 refused, 0 OOM |
| nested100k16 | n/a | 4 completed, 12 refused, 0 OOM |
| nested197k4 | n/a | 1 completed, 3 refused, 0 OOM |

The underpriced estimate did NOT run the JVM out of memory on the real path (the parse pool admitted only 2-3 of the 16 and the rows pool gated the rest); the finding stands as a measurement
(0.59-0.74x of the live set), fixed at >= 1.26x.

## D9 round 3 (S1 collisions, S2 several levels live)

Raw: `red-evidence/d9r3-*`. Method as round 2 (`SchemaParseCountMeasure`, same sampler); the estimates are production's `SourceReadLimits.estimateParseBytes` over `JsonValueScan.scanWide`.

| shape | columns | live (MiB, larger of two runs) | estimate before | estimate after | after / live |
| -- | -- | -- | -- | -- | -- |
| nw2500x30x8 (8 levels x 75,000 distinct keys, 2,500 rows) | 525,001 | 181.3 | 137.2 (0.76x) | 257.3 | 1.42 |
| nw3000x24x10 (10 levels x 72,000, 3,000 rows) | 648,001 | 197.5 | 161.5 (0.82x) | 309.8 | 1.57 |

S1: 65,536 keys sharing one FNV-1a hash scanned as width 1 (estimate 42.7 MiB against 54.8 MiB for a same-size body of ordinary keys); with SipHash-2-4 under a per-process key the scan reports within 5% of 65,536 for every key tried.

Ordinary replies, estimate before and after (MiB): see `design.md` D9 round 3; every measured ordinary shape is unchanged to the digit except Sleeper 169.3 -> 169.4 and X1 307.0 -> 306.9, dj100000x9 387.9 -> 388.0 (still refused too dense).
