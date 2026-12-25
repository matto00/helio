# Heap of a prefix read (task 7.10)

## Method

`ObjectUnionHeapSpec`, run with `HELIO_OBJECT_HEAP_EVIDENCE_PATH` set, in a forked test JVM with `-Xmx2g`. A sampler thread takes the used heap
after GC in a loop while the read runs. `peak` is the largest sample minus a double-GC reading taken before the read; `retained` is the reading with
only the result held. Each shape runs five times and the largest figures are kept. Object bytes are built per content request, so only what the read
itself holds is counted. The runner's report is `heap-report.txt`, unchanged.

Single-object shapes go through `ObjectStorageRead.read` (the unchanged single path), unions through `ObjectUnionRead.read`.

## Result

The worst union read measured holds materially more than the worst single-object read measured here. These are the worst of the shapes
measured, not a proven worst case (many small value-dense objects were not measured); the actual bound on the kept rows is the 192 MB
estimate:

| | peak | retained |
| --- | --- | --- |
| Worst single object (S2, a 15 MiB CSV) | 79.4 MiB | 47.3 MiB |
| Worst measured successful union (U3, 64 MiB over 5 objects) | 128.8 MiB | 90.7 MiB |
| Worst measured refused union (U6, over the 192 MB budget) | 140.5 MiB | n/a |

About 1.6 to 1.8 times. The cause is the design's own bounds: one union read may cover 64 MiB of object bytes, a single object 15 MiB, so more rows
are kept. The number of objects and the grouping make little difference (U1 to U3 are within 2 MiB of each other). It stays under the 192 MB a read may
hold by its own estimate (the SQL read's limit), and only one large read runs at a time per instance (`LargeReadPermits = 1`, unchanged). The rows
estimate that is charged and bounded (about 180 MB for U1 to U4) is well above what the heap showed for those rows (about 91 MiB).

Not measured: a Parquet union (its decode runs in a child JVM, outside this heap), and a run's later stages, which are the same for a single
object holding the same rows.
