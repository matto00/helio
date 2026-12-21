## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed HEAD 572f9d54a3138c47f324649106d07e102839e8d8 (planning artifacts untracked in the change dir). Sources:
parquet-mr 1.13.1 under `/home/matt/Development/helio/.concertino/scratch/HEL-578/skeptic-src/{column,hadoop,format}`.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/object-storage-format-parse/hel-578`.
- **Owner rulings**: `events.jsonl` line 9 (`encoding-allowlist-and-rle-prescan`, HEL-578-1797630319098-105cd6) and line 14
  (`harden-fully-in-ticket`, HEL-578-1797634538320-35234a), both `answer_source: human`. tasks.md C1/C2 and
  workflow-state CONSTRAINTS restate them. I did not reopen either choice.
- **Budget arithmetic** (shell): 82x750,000x2 + 17x48,234,496/4 + 2x15,728,640 + 33,554,432 + 8,388,608 = **401,396,928**
  (17x48,234,496 is divisible by 4 exactly). `DefaultReadBudgetBytes` = `DefaultReadBudgetMb * Mb`
  (`SourceReadLimits.scala:53`), 402,653,184 per the design. Headroom: **1,256,256 B (0.31%)**. `MaxJsonValues` = 750000L
  (`SourceReadLimits.scala:21`), and the 82/82/17-over-4 factors match `estimateParseBytes` (`:47-51`). The arithmetic is
  correct. Its completeness is not, because with 1.2 MB of headroom any unaccounted term breaks it (CR1-CR3).
- **Round-3 CR1 (chunk ranges)**: (k) adds the per-chunk "inside the input" check. The second half of that CR, "each row
  group's total <= the input length", was dropped. See CR1. **Partially resolved.**
- **Round-3 CR2 (thrift decode)**: (i) `ThriftCompactWalk` over the footer (j) and every page header (l), refusing a
  list/set/map count or a binary length larger than the bytes left. This closes `new ArrayList(N)` for STRUCT lists and
  the 100 MiB `readBinary` path. **Resolved**, subject to the footer-reserve measurement in CR4.
- **Round-3 CR3 (contiguous rebuild)**: (m) rebuilds every page from one array of at most `maxPageBytes`. It covers the
  read-once snappy/gzip stream and the `MultiBufferInputStream.slice` allocation, and it has a forged PLAIN-length fixture.
  **Resolved.**
- **Round-3 CR4 (hybrid streams, v2)**: (g2) now names:
  - v1 levels, present only at max level > 0 and 4-byte prefixed;
  - v2 levels by the header byte lengths, with no prefix;
  - RLE booleans in v1 **and** v2;
  - dictionary indices after the bit-width byte.

  D10 adds v1+v2 samples and forged v1/v2 run headers. **Resolved.**
- **Round-3 non-blocking notes**: D10 preserves varint widths, and an out-of-range test is implied by the NonFatal path.
  Adopted.
- **Read pipeline, traced to confirm the hook points**:
  - `withCodecFactory` exists (`ParquetReadOptions.java:269`), and `readAllPages` takes its decompressor from
    `options.getCodecFactory()` (`ParquetFileReader.java:1664`), so (e) sits at the right point.
  - `internalReadRowGroup` runs every `ConsecutivePartList.readAll` (`:989-991`) before any `readChunkPages`
    (`:992-994`).
  - `readAllPages` builds the whole row group's page list eagerly (`:1552-1650`).
- **Ticket and brief coverage**:
  - Per-format happy and malformed tests, precedence, the envelope stub (D9), the CSV red-first characterization (1.1),
    the committed generator (1.2), the README (4.1), mutations (5.3), and no UI and no migration are all covered.
  - No TODO/TBD.
  - The file split in D1 keeps each file under 400 lines.

### Verdict: REFUTE

The ruling-2 guards (i)-(m) are sound for the allocations they name. But D6's closed budget (401,396,928 B against
402,653,184 B) and the spec's "refused before the Parquet reader parses or allocates for the claimed size" are still
not true against parquet-mr 1.13.1.

- One round-3 requirement was dropped (CR1).
- I found **two NEW allocation classes beyond (i)-(m)** (CR2, CR3). Under C2 these escalate to the owner. They are
  labelled below as new classes, separate from refinements of existing guards.

### Change Requests

1. **REFINEMENT of (k): bound each row group's total read, not only each chunk's range.**
   - `internalReadRowGroup` groups a row group's chunks into `ConsecutivePartList`s (`ParquetFileReader.java:976-986`) and
     calls `readAll` on every list before any page is read (`:989-991`).
   - Each `readAll` allocates `length` bytes (`:1832-1847`), and the buffers stay live through `readChunkPages`.
   - Chunks may **overlap**. If N leaf chunks each claim the same in-input range `[4, 15 MiB)`, every chunk passes (k) as
     written, yet the read allocates about N x 15 MiB. Ten columns is about 150 MB.
   - (b)'s top-level-field cap and (d)'s `total_uncompressed_size` do not prevent this: the uncompressed size is a separate
     footer field the forger sets small.
   - This is exactly the half of round-3 CR1 the revision dropped. Add both:
     - "sum of `getTotalSize` over a row group's projected chunks <= input length", or "chunk ranges within a row group do
       not overlap";
     - a forged fixture (two chunks with an identical range) and a 5.3 mutation.
   - The budget term "row-group copy <= 15,728,640" is only true with this check.

2. **NEW ALLOCATION CLASS N1: parquet-mr's eagerly built per-row-group page list and its retained page statistics.** This
   is not a refinement of (i)-(m).
   - **Where.** `readAllPages` (`ParquetFileReader.java:1552`, `1563-1650`) builds a `DataPageV1`/`DataPageV2` for every
     page header of every chunk in the row group, before any value is decoded:
     - a page object;
     - a `BytesInput` over buffer slices;
     - a `Statistics` from `fromParquetStatistics` (`:1613-1616`, `:1641-1644`).

     All of them live in `pagesInChunk` for the whole row group.
   - **How many pages.** The loop runs `while valuesCountReadSoFar < chunk valueCount` (`:1669-1672`), so **zero-value
     pages** (`num_values = 0`, `compressed_page_size = 0`, about 17 B of compact header each) repeat until the chunk
     bytes run out.
     - (c) bounds values, not pages.
     - (l) bounds each page's sizes and the decoded running sum, not the page count. A zero-size page adds 0 to both.
     - So a 15 MiB object can carry on the order of 900k page objects. At a few hundred bytes each, that is hundreds of MB.
   - **Statistics retention.** `fromParquetStatisticsInternal` (`ParquetMetadataConverter.java:790-830`) passes
     `min_value.array()`/`max_value.array()` to `BinaryStatistics.setMinMaxFromBytes`, which keeps them through
     `Binary.fromReusedByteArray` (`BinaryStatistics.java:84-87`).
     - Thrift's `readBinary` over a `TIOStreamTransport` copies those bytes out of the stream, so page-header statistics
       are a **second retained copy** of up to the whole row group's bytes, about 15 MiB.
     - (i)/(l) bound each binary to the bytes left. That bounds this term but does not remove it.
   - **Budget.** Neither term is in the 401,396,928 B budget, and either one alone exceeds the 1,256,256 B headroom.
   - **Required.**
     - Name this class and route it to the owner (C2).
     - A natural fix is a refinement of (l): refuse data pages with `num_values <= 0`, and/or cap pages per chunk and per
       row group (for example pages <= the chunk's value count). Then add a budget term for per-page objects plus retained
       statistics bytes, with a measured per-page cost.
     - Add a forged fixture (many zero-value pages; large page-header statistics) and a 5.3 mutation.

3. **NEW ALLOCATION CLASS N2: schema-shape-driven reader construction and recursion.** This is not a refinement of
   (i)-(m).
   - **Depth is not bounded.** (i)'s depth limit of 32 bounds thrift *struct nesting*. The Parquet logical schema is a
     *flat* `list<SchemaElement>` linked by `num_children`, so nothing in (a)-(m) bounds the schema's nesting depth, its
     maximum definition or repetition levels, or its leaf count.
   - **Allocation sites.**
     - `RecordReaderImplementation.java:339-344` allocates `Case[fieldPath.length][maxDefinitionLevel+1][maxRepetitionLevel+1]`
       **per leaf** when the record reader is built (after `readNextRowGroup`, before the first record). The only cap is
       `firstIndexForLevel = new int[256]` (`:258`, `:279/287`), which caps repetition level only.
     - Example: one leaf at depth 2,000 with 255 repeated ancestors is 2,000 x 2,001 x 256 ≈ 1.0e9 references (about
       4 GB). Its footer cost is a 2,000-element schema plus one chunk with a 2,000-segment `path_in_schema`, tens of KB
       and well within `maxFooterBytes`.
     - Every row, cell and value check passes, because the file has one row and one value.
     - Per-leaf reader machinery for a flat schema with tens of thousands of leaves (`ColumnReader`, converters, `State`
       per leaf, `:252-311`) is also not in the budget, and neither is the 32x reserve, which covers the parsed footer only.
   - **Recursion.** `ParquetMetadataConverter.buildChildren` (`:1674-1711`) and `ColumnIOFactory.ColumnIOCreatorVisitor`
     (`ColumnIOFactory.java:63-72`) recurse once per schema level, so a deep enough schema throws
     `StackOverflowError` inside `ParquetFileReader.open`.
     - That is a `VirtualMachineError`, which Scala `NonFatal` does **not** match.
     - So D6's "Every NonFatal reader exception -> one curated message" lets it escape. That breaks the spec's "parsing
       SHALL NOT throw" and AC "never a raw parser stack trace", whatever the memory outcome.
   - **Required.**
     - Name this class and route it to the owner.
     - A natural fix is a refinement of (j): while walking the footer, track `num_children` to compute schema depth and
       leaf count; refuse depth above a small cap (for example 32, stated) and leaves above a stated cap, before `open`.
     - Add a budget term for the per-leaf reader cost at that cap, measured like 1.4.
     - Add forged fixtures (deep schema; many leaves), tests and 5.3 mutations.

4. **REFINEMENT of task 1.4 and D6: define "worst-case footer" adversarially and measure the peak during `open`.**
   - Task 1.4 says "a parsed worst-case 1 MiB footer (many column chunks with statistics)". The footer is attacker
     controlled, so the worst case is the **densest objects-per-byte** shape that (i)/(j) admit, not a realistic one.
     Examples of dense shapes:
     - `column_orders` as a list of 1-byte empty `ColumnOrder` unions;
     - minimal required-field structs;
     - `list<i64>`/`list<i32>` of 2-byte varints (boxed outside the small-integer cache);
     - `key_value_metadata` of empty strings.
   - The thrift `FileMetaData` and the converted `ParquetMetadata` coexist inside `readParquetMetadata`, so the
     measurement must capture **peak heap during `open`**, not the retained `ParquetMetadata` after it.
   - Revise 1.4 to:
     - enumerate the shapes measured, reporting the maximum;
     - measure transient peak;
     - state the escalation threshold explicitly. With 1,256,256 B headroom, any measurement above 34,810,688 B
       (reserve + headroom) breaks D6, not only one above 32 MiB.
   - Alternatively, have (j)'s walk also cap total footer elements (structs plus list items), so the reserve rests on a
     cap rather than an estimate.

### Non-blocking notes

- **Live pages.** D6 budgets "one rebuilt page", but `RecordReaderImplementation` reads all leaves in lockstep, so every
  leaf's current rebuilt page is live at once. (e) and (l)'s running decoded sum bounds them together at 46 MiB. Say
  explicitly whether the 17/4 x decoded term covers those live page arrays, or the bound is understated by up to
  46 MiB - 8 MiB.
- **Encoding assertions in the generator.** `gen_parquet_fixtures.py` should assert (through pyarrow metadata
  `encodings`) that the v2 sample's boolean column really is RLE, the dictionary columns really are dictionary-encoded,
  and the delta column really is DELTA_BINARY_PACKED. Otherwise a pyarrow default change silently turns a guard fixture
  into a vacuous one.
- **v2 level lengths.** (l) should also require v2 `repetition_levels_byte_length` and `definition_levels_byte_length`
  to be >= 0 with their sum <= `compressed_page_size`. parquet-mr computes
  `dataSize = compressed - rl - dl` (`ParquetFileReader.java:1629`) unchecked. That gives an exception, not an
  allocation, so it is harmless, but it is cheap to refuse up front.
- **Wording.** D6 says the `PageReadStore` is "handed to `ColumnIOFactory`". It is handed to
  `MessageColumnIO.getRecordReader(pages, materializer)`.
