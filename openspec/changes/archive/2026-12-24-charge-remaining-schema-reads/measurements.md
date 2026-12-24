# Measurements (HEL-2239)

Every "Sleeper" figure in this file comes from a SYNTHETIC row of 656,710 columns x 16-character names, built inside Postgres. It is not the real Sleeper reply.
All "main" figures are on base 4d3988e12 with no implementation code. Machine: 12 CPUs, Java 21.0.13. Raw runner output is in `red-evidence/`.

## Task 1.2: whole parses per route family, on main

`WideSchemaReadCountsSpec` (gated by `HELIO_WIDE_SCHEMA_COUNTS=1` until the stage that makes it green). File: `red-evidence/t12-counts-main.runner.txt`.
39 families are red (1 to 6 whole parses of the seeded list each), target 0. 5 are already 0 and stay as guards: sources references,
pipeline summaries, context-details, a run over one root, step preview.

## Task 1.3: heap on main

`WideSchemaHeapSpec`, one scenario per JVM, `-Xmx1536m`, the production rows pool, the harness's 256 MiB of other live data (see the note below).
Files: `red-evidence/t13-heap-main-<scenario>.{evidence,runner}.txt`.

| scenario (design D9 run)                              | result on main |
| ----------------------------------------------------- | -------------- |
| `analyze3-2steps`, `analyze3-5steps`                  | OutOfMemoryError; no request answered |
| `analyze1-2steps` (one alone, empty pool)             | OutOfMemoryError, JVM exited |
| `analyze1-drift` (two deriving steps, drifted)        | OutOfMemoryError, JVM exited |
| `analyze1-newbaseline` (narrow baseline, wide list)   | OutOfMemoryError, JVM exited |
| `context1`, `context3`                                | OutOfMemoryError, JVM exited |
| `assemble1`, `assemble3`                              | OutOfMemoryError; no answer in 6 minutes |
| `detail1` (one alone)                                 | **succeeds** (3.5 s), peak 741.5 MiB above baseline |
| `detail3`                                             | OutOfMemoryError; no answer in 6 minutes |
| `list1-3wide` (one list of 3 Sleeper sources), `list3-3wide` | OutOfMemoryError, JVM exited |

`detail1` is green on main by itself; the red D9 run for that path is `detail3`.

### Note: the ballast takes 511 MiB, not 256 MiB

The harness keeps the repository's convention (`StoredRootHeapSpec`, `SchemaReplyFixedHeapSpec`): 256 arrays of 1 MiB. At this heap the G1 region is 1 MiB,
so each array is humongous and takes two regions: the probe `red-evidence/t13-ballast-probe.txt` reads 511 MiB for them. The runs are therefore stricter than
"256 MiB of other live data" by about 256 MiB. The convention was not changed here (that would loosen the proof against HEL-2215's). Task 3.2 should read its
pass conditions with this in mind.

## Task 1.4: list baseline on main and the bucket-statement prototype

`WideSchemaListMeasureSpec`, `-Xmx2g` (the 3-wide list does not finish at the heap harness's settings on main), no ballast, response consumed as a stream.
Files: `red-evidence/t14-list-main.{evidence,runner}.txt`.

| page                                   | main time, 3 runs (ms)  | statements | body bytes  |
| -------------------------------------- | ----------------------- | ---------- | ----------- |
| 200 sources of 100 columns of 32 chars | 647 (cold), 100, 91     | 3          | 2,656,136   |
| 1 Sleeper source                       | 871, 863, 769           | 3          | 65,014,513  |
| 3 Sleeper sources                      | 2325, 2272, 2161        | 3          | 195,043,451 |

Prototype (test code): a per-source, per-N-ordinals precount, then one statement per bucket
(`unnest(ids, lo, hi, version)` joined to `data_sources` on id, owner and `updated_at`, `jsonb_path_query_array` range, `WITH ORDINALITY`), decoded through
`schemaFieldOf` and serialized with the response's element format (the bytes match the body).

| page, N              | precount ms | statements | query + decode ms (slowest bucket) | element JSON ms | total ms |
| -------------------- | ----------- | ---------- | ---------------------------------- | --------------- | -------- |
| 1 wide, 10,000       | 598         | 66         | 987 (22)                           | 200             | 1785     |
| 1 wide, 25,000       | 570         | 27         | 808 (34)                           | 169             | 1547     |
| 1 wide, 50,000       | 584         | 14         | 842 (70)                           | 182             | 1608     |
| 1 wide, 100,000      | 577         | 7          | 767 (118)                          | 190             | 1534     |
| 3 wide, 50,000       | 1838        | 42         | 2549 (70)                          | 539             | 4926     |
| 200 narrow, 50,000   | 19          | 1          | 23 (23)                            | 6               | 48       |

**N = 50,000** (the design's starting value). Larger or smaller N from 25,000 to 100,000 changes the total by under 5%; 10,000 is about 11% slower.

**One-Sleeper list against the 2x stop point: under it, narrowly.** The prototype takes 1608 ms against main's median 863 ms (1.86x). Two earlier runs of the
same harness gave 1.89x and 1.98x (main medians 805 and 806 ms). The prototype leaves out the page-row read, the up-front transaction and the chunked writer, so
the real route has little or no room. The precount is about a third of the total. Running HEL-2238's surrogate regexp only for names whose byte length differs
from their length gives the same counts about 100 ms sooner per Sleeper source (580 to 470 ms; 1850 to 1530 ms for three).

**60 s deadline margin (3 wide).** Server side 4.9 s in the prototype, far under the 20 s stop point. That leaves 55 s to move 195,043,451 bytes (186 MiB): a
client needs about 28 Mbit/s (design estimated 25). The 5-step Sleeper analyze body could not be measured on main (it runs out of memory); task 3.2 measures it.

## Stage 3: heap after the analysis paths (same harness, same settings)

Run on the stage 3 code (origin/main merged), one scenario per JVM, `-Xmx1536m`, production rows pool; the ballast is the same 511 MiB as on main.
Raw files: `evidence/s3-heap-<scenario>.{evidence,runner}.txt`. Every scenario finished; no OutOfMemoryError.

| scenario | answers | peak live above baseline (MiB) | highest used heap (MiB) | slowest request (ms) | main |
| --- | --- | --- | --- | --- | --- |
| `analyze1-2steps` | 200 (147,760,420 bytes) | 97.4 | 1194 | 4924 | OOM |
| `analyze1-drift` | 200 | 117.6 | 1251 | 7310 | OOM |
| `analyze1-newbaseline` | 200 | 110.1 | 1217 | 6254 | OOM |
| `analyze3-2steps` | 200, 503, 503 | 157.5 | 1388 | 5304 | OOM |
| `analyze3-5steps` | 200 (325,072,477 bytes), 503, 503 | 142.1 | 1260 | 6635 | OOM |
| `context1` | 200 (591,040,691 bytes) | 84.1 | 1320 | 8490 | OOM |
| `context3` | 200, 200, 200 | 166.2 | 1417 | 18467 | OOM |
| `assemble1` | 200 | 86.0 | 761 | 5471 | OOM |
| `assemble3` | 200, 200, 200 | 169.4 | 901 | 9969 | OOM |
| `detail1` | answered | 84.5 | 721 | 3025 | answered, 741.5 |
| `detail3` | 3 answered | 160.5 | 877 | 5038 | OOM |

The estimate of one Sleeper list is 156 MiB, so every peak is within its charge. The times include the harness reading the body at memory speed.

**60 s send deadline.** The server side of the largest bodies is well under 20 s. A client has to take 325 MB (5-step analyze) within 60 s, about 43
Mbit/s, and 591 MB (context-analyze of five pipelines over one Sleeper-sized source) about 79 Mbit/s. The design estimated the analyze figure; the
context-analyze figure is new here. A slower client is cut off where main ran out of memory.

**Mutations (task 3.3, the analysis paths)**, each run over `WideSchemaAnalysisClaimSpec` and reverted: claim dropped 10 of 19 red, derived charge
dropped 1 red, floor removed 7 red, the workspace read's unit never closed 4 red (`evidence/s3-mut*.txt`).

**Stage 4 figures are in the section at the end of this file.**

**Known (skeptic-design-4 note 5), not measured here:** when every column of a Sleeper-sized source changed name, list plus by-position drift is about
342 MiB of 352, so one deriving step would be refused as too wide on an empty pool.

## Stage 4 (task 3.2): sources list, rename and patch sets

Same synthetic rows and machine. Raw files: `evidence/s4-heap-<scenario>.{evidence,runner}.txt`, `evidence/s4-list-*.txt`. No OutOfMemoryError anywhere.

### STOP POINT TRIPPED, open: a one-Sleeper list takes over 2x main's time

| page | main median (ms) | real route, 3 runs (ms) | after the cheap fixes, 3 runs (ms) | statements main / now | bytes |
| --- | --- | --- | --- | --- | --- |
| 200 narrow | 100 | 913 (cold), 170, 146 | 724 (cold), 146, 139 | 3 / 6 | identical |
| 1 Sleeper | 863 | 2165, 2075, 2063 | 2035, 1986, 1954 | 3 / 32 | identical |
| 3 Sleeper | 2272 | 6161, 6239, 6329 | 5923, 5818, 5791 | 3 / 88 | identical |

One Sleeper source: **2.30x main (limit 2x, 1726 ms)**. Three Sleeper sources server side: 5.8 s, under the 20 s stop point.

Cheap causes tried once: the count statement now checks the list's shape in the same expansion it counts (it expanded the array twice), and the writer no longer
allocates a vector per element. Together they took about 100 ms (1 wide) and 400 ms (3 wide). Nothing else was tried. Where the time is, from the prototype in the
same run (1607 ms for 1 wide): precount 576 ms, bucket query and decode 847 ms (N = 10,000 to 100,000 changes this little, task 1.4), element JSON 184 ms. The
real route adds about 380 ms: page rows, the version checks, one transaction per batch (14) and chunked writing. The prototype alone was already 1.86x main, so
the design's read shape (count first, then one statement per batch) leaves no room under 2x. 200 narrow sources cost about 40 ms more (three more statements).

### Heap (`-Xmx1536m`, production rows pool, 511 MiB ballast)

| scenario | answers | peak live above baseline (MiB) | highest used (MiB) | slowest (ms) |
| --- | --- | --- | --- | --- |
| `list1-3wide` | 200 | 7.1 | 730 | 8325 |
| `list3-3wide` | 200, 200, 200 | 18.0 | 955 | 8227 |
| `patch-preview1` | 200 (130,029,113 bytes) | 425.9 | 1044 | 3736 |
| `patch-preview3` | 200, 200, 200 | 307.9 | 1173 | 6773 |
| `patch-apply1` (preview shape plus journal row) | 200 | 453.7 | 1196 | 6586 |
| `patch-resolve1` (set refused after the first edit's state was built; no body) | 404 | 131.3 | 1082 | 3608 |
| `analyze3-5steps` (re-run) | 200, 503, 503 | 138.8 | 1259 | 6285 |
| `context3` (re-run) | 200, 200, 200 | 171.0 | 1404 | 14452 |

The list is within its charge (one batch plus the ordinary lists).

**Patch sets: the request's peak is above its charge.** The D7 charge for one Sleeper-sized source is about 323 MiB; a preview peaks at 426 MiB and an apply at
454 MiB. What the charge covers (the list and its JSON copy) peaks at 131 MiB in `patch-resolve1`, so the excess is what design D7 names as uncharged: the response
body, built whole (130 MB, `before` and `after` both carry the list), and for apply the journal row. The claim is released when the service's future completes,
before the body is marshalled, so concurrent previews each marshal uncharged. Undo's `convertTo` of the journalled state: see "Undo" in the last section.

Sampling caveat: the live-heap sampler reads at intervals of at least 50 ms, so a short transient can be missed.

## Stage 5: after the rulings on the two stop points (task 3.2 closed)

This section supersedes stage 4's "STOP POINT TRIPPED". Raw files: `evidence/s5-list-*.txt`, `evidence/s5-heap-*.txt`.

### Sources list against main, same run, same machine

"main" is commit 0e6ee710d (main 4d3988e12 plus test files only) in a detached worktree; main and the final code were run alternately, twice (6 runs a row).

| page | main median (ms) | main runs | now median (ms) | now runs | ratio |
| --- | --- | --- | --- | --- | --- |
| 200 narrow (warm runs) | 94 | 101, 89, 97, 90 | 138 | 143, 133, 153, 133 | 1.47 |
| 1 Sleeper | 800 | 837, 804, 784, 860, 796, 769 | 1335 | 1465, 1339, 1332, 1389, 1307, 1298 | **1.67** (stop point 2x) |
| 3 Sleeper | 2215 | 2530, 2083, 2288, 2205, 2056, 2224 | 3835 | 3890, 3905, 3858, 3812, 3756, 3744 | 1.73 (under the 20 s stop) |

Statements: 200 narrow 3 on main, 6 now (constant); 1 Sleeper 32; 3 Sleeper 88. Bodies have the same length.

### `sizeSql` (the precount of every claimed stored read), one Sleeper source

Before 744, 724, 723 ms; after 398, 385, 387 ms; same entry and name-character counts (`StoredSchemaSizeCountsSpec` pins them over the awkward documents).

### Heap (`-Xmx1536m`, production rows pool, 511 MiB ballast)

| scenario | answers | peak live above baseline (MiB) | highest used (MiB) | slowest (ms) |
| --- | --- | --- | --- | --- |
| `list1-3wide` | 200 | 7.0 | 729 | 5686 |
| `list3-3wide` | 200, 200, 200 | 20.3 | 961 | 6343 |
| `patch-preview1` | 200 | 305.6 | 1172 | 3614 |
| `patch-preview3` | 200, 200, 200 | 427.1 | 1207 | 7324 |
| `patch-apply1` | 200 | 453.7 | 1173 | 6600 |
| `patch-apply3` | 200, 200, 200 | 459.4 | 1215 | 14660 |

No OutOfMemoryError. The list's charge is now constant: `heldBytes(50,000, 4,000,000)`, about 37 MiB, plus the held ordinary lists.

Patch sets: the unit is now held until the response is marshalled, so two wide sets do not build their bodies at once (`apply3` peaks like `apply1`). The
request peak is still above the D7 charge of about 323 MiB, by the response body and journal row that design.md leaves outside it; stage 4's `patch-resolve1`
put what the charge covers at 131 MiB. The live sampler is coarse: one `preview1` run read 426 MiB and the next 306. A marshalled response still being sent is
no longer charged, so a slow client's body adds to the next request's.

## After evaluation 3: what a patch-set edit keeps, and undo

### The list and its JSON copy together (`evidence/t82-state-copy-size.txt`, one JVM, heap after repeated `System.gc`)

Corrected after evaluation 4: these figures were first labelled as the copy alone. The parsed list was still referenced while they were taken, so
they are the list and the copy together (an upper bound of the copy). `evidence/t92-state-both-size.txt` separates them: for 656,710 columns of 16
characters the list alone keeps 66,098,616 bytes, list and copy 211,031,136, the copy alone 181,746,272 (173 MiB); 4 and 8 characters keep
206,956,128 and 205,793,608 together.

| columns | name characters each | list and copy retain (bytes) | `saveBytes` | `stateCopyBytes` |
| --- | --- | --- | --- | --- |
| 656,710 | 16 | 211,134,392 (201 MiB) | 178,360,276 (0.84x) | 258,478,576 (1.22x) |
| 100,000 | 8 | 32,437,680 | 0.69x | 1.19x |
| 400,000 | 64 | 147,739,944 | 1.65x | 1.33x |
| 100,000 | 16, outside Latin-1 | 33,773,080 | 0.83x | 1.19x |
| 3,000 | 800, outside Latin-1 | 5,716,576 | 3.21x | 1.21x |

So the edit's claim of `heldBytes + saveBytes` is not "155 MiB of list and 170 MiB of copy": the copy alone is about 173 MiB, and the parsed list
shares its name strings with it, so dropping the list frees about 28 MiB. Giving `heldBytes` back and leaving `saveBytes` would have charged 170 MiB
for 173 MiB, under the 1.10 margin.

### Patch-set heap on the final code (`evidence/s8-heap-*`, `-Xmx1536m`, production pool, 256 MiB other live data)

| scenario | answers | peak live above baseline (MiB) | highest used (MiB) | slowest (ms) |
| --- | --- | --- | --- | --- |
| `patch-preview1` | 200 | 305.7 | 1168 | 3016 |
| `patch-preview3` | 200, 200, 200 | 427.6 | 1177 | 6149 |
| `patch-apply1` | 200 | 430.8 | 1171 | 5726 |
| `patch-apply3` | 200, 200, 200 | 428.1 | 1175 | 13628 |
| `patch-resolve1` (state built, set then refused; no body) | 404 | 204.1 | 1017 | 2663 |
| `patch-sqlroot1` (rename beside a create over an inline SQL root) | 200 | 426.7 | 1169 | 5842 |

No OutOfMemoryError. `patch-resolve1`'s 204 MiB agrees with the copy's measured 201 MiB; the 131 MiB stage 4 reported for it was a sampler miss.

### Undo (measured by evaluation 3 on 1fdfbed15, its `evaluation-3-heap.txt`; not re-run here)

An undo of one Sleeper-sized rename reads the journal row (two copies of the list) as a JSON tree, which this change leaves as it was. Peak live above
baseline: 945 MiB against 1,090 MiB on main with 255 MiB of other live data, and 983 against 1,123 MiB with none; both answer 200. With 511 MiB of other live
data this code runs out of memory, and main needs about 145 MiB more. So such an undo needs about 950 MiB, less than on main, and can still exhaust the heap
of a busy instance.
