## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 572f9d54a3138c47f324649106d07e102839e8d8. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=feature/object-storage-format-parse/hel-578`.
- **Round-1 CR1 (JSON value budget): resolved.**
  - `JsonValueScan` is `private[connectors] object` (`JsonValueScan.scala:12`). Its only main-code caller is `RestRequestIssuer.scala:176,180`.
  - `private[helio]` is a legal widening because the new package sits under `com.helio`. It changes visibility only, and no code changes.
  - `count(body: ByteString, stopAbove)` matches D5a's call.
  - Keys are never more than values in valid JSON, so "at most as many keys" holds.
  - D5a arithmetic: 82 x 1.5M + 15 MiB x 17/4 = 189,846,720 B, which is under `DefaultReadBudgetBytes` = 402,653,184 B (`SourceReadLimits.scala:34,51,53`). Correct.
  - Spec scenario "Few rows but too many JSON values", task 3.4 and the 5.3 mutation are present.
- **Round-1 CR3 (D7 caps and message): resolved.**
  - D7 now uses `CsvLimits.scan` (pure; `CsvLimits.scala:35`) against parameter `Caps`.
  - Every format returns one message, `ObjectFormatLimits.message`. `CsvLimits.message` is untouched.
  - Test sizing is stated: small `Caps`, the real-default byte cap once, and the Parquet fixtures at the defaults.
- **Round-1 CR4 (caller's read): resolved in substance.** D11 and task 4.1 state the size check before the read and the `LargeReadGate.withPermit` requirement.
- **Round-1 non-blocking notes: addressed.**
  - The `RestRootSelector` rationale is in D4.
  - D9 does the Left path through the envelope with a repository that fails if called, and checks the Right path directly, so no DB is needed.
  - pyarrow is pinned.
  - The CSV strictness goes in the README.
- **Parquet API claims, checked against the 1.13.1 sources jars in the coursier cache.** I unzipped them to `.concertino/scratch/HEL-578/skeptic-src/`.
  - `ColumnChunkMetaData.getValueCount`/`getTotalUncompressedSize` exist (`ColumnChunkMetaData.java:273,278`).
  - `RecordMaterializer` is abstract with `getRootConverter`/`getCurrentRecord` (`RecordMaterializer.java:32-48`).
  - `MessageColumnIO.getRecordReader(PageReadStore, RecordMaterializer)` exists (`:78`).
  - So a custom materializer can count values in its converters. Claim confirmed.
- **Footer-understates backstop test: buildable as planned.** Task 3.5's `private[formats]` entry skips the footer checks, so the honest 800k-list fixture drives the converter-level budget. No forged footer is needed.
- **Round-1 CR2 (Parquet bound): NOT fully resolved. See CR1 below.** I read where parquet-mr allocates during decode:
  - `ColumnChunkPageReadStore.java:139,193,236` call `decompressor.decompress(bytes, <page header uncompressed size>)`.
  - `CodecFactory.HeapBytesDecompressor` turns that into `BytesInput.from(is, uncompressedSize)`, whose `toByteArray` does `new byte[byteCount]` (`BytesInput.java:285`). The size comes from `pageHeader.getUncompressed_page_size()` (`ParquetFileReader.java:1575`).
  - `PlainBinaryDictionary` does `new Binary[dictionaryPage.getDictionarySize()]` (`PlainValuesDictionary.java:92`). The size comes from `dicHeader.getNum_values()` (`ParquetFileReader.java:1594`).
  - `RunLengthBitPackingHybridDecoder.readNext` does `new int[numGroups * 8]`, with `numGroups` taken from a varint inside the page (`RunLengthBitPackingHybridDecoder.java:90-94`).
  - Every one of these runs before any converter callback, and none is covered by footer checks (a)-(d).
- **D6 arithmetic.**
  - 82 x 1.5M + 60 MiB x 17/4 = 390,386,880 B, under 402,653,184 B as stated.
  - It leaves out bytes the layer itself holds: the input array (up to 15 MiB) and the row group's compressed chunks. `readNextRowGroup` copies those into allocator buffers (`ParquetFileReader.java:1842-1846`). With both added, the total is 421,844,160 B, which is over the budget. See CR2.
- **Ticket and brief coverage.**
  - Per-format happy and malformed tests, precedence, envelope, red-first characterization of the CSV run path, committed generator, README, the 400-line split rule, no migration and no UI are all planned.
  - No TODO/TBD placeholders.

### Verdict: REFUTE

JSON, NDJSON and CSV are now soundly bounded, and three of the four round-1 change requests are genuinely resolved. The Parquet bound, which the brief requires to be stated and tested, still has a gap. D6 says "`OutOfMemoryError` is never caught; the checks above exist so it cannot be reached". That is false for this reader:

- parquet-mr sizes several allocations from page-level metadata that the attacker controls.
- Those allocations happen before any footer value or converter count is consulted.
- So a Parquet object of a few KB with an honest footer can request multi-GB arrays.

This is the same class of defect round-1 CR2 named (footer values are attacker-controlled), one level down.

### Change Requests

1. **Parquet: bound the reader's own page-level allocations, not just footer values and converter output.** Revise D6, the spec's "Bounded memory" requirement and tasks 1.2/1.3/3.5/5.3 so that:
   - a. **Data and dictionary page decompression is refused before it allocates.**
     - Pass a guarding `CompressionCodecFactory` through `ParquetReadOptions.builder().withCodecFactory(...)` (`ParquetReadOptions.java:269`).
     - It wraps the default factory. Its decompressor refuses, before delegating, any `decompress(bytes, uncompressedSize)` whose declared size would take the running decoded total past `caps.maxDecodedBytes`.
     - This also closes the gap where a page header disagrees with the footer's `getTotalUncompressedSize`.
   - b. **Dictionary size is checked before the dictionary is built.**
     - Wrap the `PageReadStore`'s `PageReader`s.
     - Refuse a `DictionaryPage` whose `getDictionarySize()` is over the remaining value budget, or is impossible for its byte length (a binary entry is at least 4 bytes).
     - Refuse a `DataPage` whose `getValueCount()` is over the remaining value budget.
     - Count dictionary entries toward the value budget: an honest 60 MiB dictionary of 1-byte strings is about 12.5M `Binary` objects, and the D6 estimate does not count them.
   - c. **Decoder-internal allocations that no hook reaches** (the RLE/bit-packed run header, `RunLengthBitPackingHybridDecoder.java:90-94`). State the chosen defence explicitly and test it. Examples:
     - a narrowly scoped handling of single-allocation `OutOfMemoryError` inside the Parquet decode only, with the reason it is safe (the failed allocation consumed no heap); or
     - a raised `ESCALATION` that offers the owner the residual risk with options, including a reader without this flaw.
     - Do not keep the sentence claiming OOM is unreachable.
   - d. **Fixtures and tests.**
     - Add generated, forged fixtures, each a few KB: a page header declaring a huge `uncompressed_page_size`, a dictionary page declaring a huge `num_values`, and, if (c) is defended in code, a bit-packed run header with a huge group count.
     - Produce each by a documented byte patch in `gen_parquet_fixtures.py` of a pyarrow-written file.
     - Each must yield the curated limits `Left`, never an OOM.
     - Add a 5.3 mutation that disables each guard and turns its test red.
2. **D6 arithmetic must count everything the layer holds, in bytes.**
   - Restate the worst case as: 82 x values + 82 x keys + 17/4 x decoded bytes + input bytes (`caps.maxBytes`) + the compressed row-group copy (up to `caps.maxBytes`).
   - At the current caps this is 421,844,160 B, over `DefaultReadBudgetBytes` (402,653,184 B).
   - Either lower `maxDecodedBytes` (for example, 52 MiB gives 386,192,576 B) or justify the overrun.
   - Write the totals in bytes. "~= 390 MB ... at the 384 MB budget" reads as over budget even though it is under.
   - Say that the 17/4 body factor was measured for JSON bodies and is applied to Parquet page bytes by analogy.
3. **proposal.md contradicts the design on the memory bound.** "Memory bound: every format is held to `CsvLimits` (byte, row and cell caps) before rows are materialised" is now false. Revise it to name the JSON value count (D5a), the Parquet footer, page and decode budgets (D6), and the caller contract (D11).

### Non-blocking notes

- **D9's equality is a tautology.** `inferSchemaFromRows(rows) == fromJson(JsArray(rows))` is true by definition (`SchemaInferenceEngine.scala:32`). The expected field names and types assertion carries the proof, so drop the equality or say it is a smoke check.
- **String backstop.** Check `Binary.length()` against the remaining decoded budget before calling `toStringUsingUTF8`, so the String is never built past the cap.
- **For the D11 README paragraph (callers):**
  - `ObjectFormatLimits.message` is not recognised by `SourceReadLimits.isLimitError` (`SourceReadLimits.scala:83-89`), so on the run path it would not surface as a limit refusal unless HEL-564/568 register it.
  - `LargeReadGate.withPermit` only takes a permit when `limit > systemDefault` (`LargeReadGate.scala:26`), so say exactly how a caller forces it.
  - `BusyMessage` says "large REST reads".
- **CSV column order.** The moved CSV loader returns `Map` rows, so header order is lost in the `JsObject`. This is consistent with JSON and REST today. Worth one line in the README.
