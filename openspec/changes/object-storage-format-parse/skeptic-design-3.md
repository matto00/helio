## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD 572f9d54a3138c47f324649106d07e102839e8d8. The planning artifacts are untracked in the change dir. Sources: the parquet 1.13.1 sources under `.concertino/scratch/HEL-578/skeptic-src/{column,common,hadoop}`, plus `parquet-format-structures-1.13.1` (sources and the jar with its shaded thrift 0.16, inspected with `javap`). I extracted those two into `skeptic-src/format` and `skeptic-src/format-bin`.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/object-storage-format-parse/hel-578`.
- **Owner ruling.** `events.jsonl` line 9 has `escalation.answered` with answer `encoding-allowlist-and-rle-prescan` for HEL-578-1797630319098-105cd6. D6(g) and tasks.md C1 implement that option.
- **Round-2 CR1, page-level allocations.**
  - a: (e) codec guard is planned. **Resolved.**
  - b: (f) dictionary and data-page counts, with dictionary entries counted toward the value budget, are planned. **Resolved.**
  - c: the OOM-unreachable sentence is gone and the run-header defence is the owner's (g). **Resolved.**
  - d: forged fixtures and a mutation for each guard are listed. **Resolved**, subject to CR4 below.
- **Round-2 CR2, arithmetic.** The worst case is 82 x 750,000 x 2 + 17/4 x 54,525,952 + 2 x 15,728,640 = 123,000,000 + 231,735,296 + 31,457,280 = 386,192,576 B. That is under `DefaultReadBudgetBytes`, and the measured-by-analogy caveat is stated. **Resolved as arithmetic.** The "compressed row-group copy <= 15,728,640" term is assumed, though, not enforced. See CR1.
- **Round-2 CR3, proposal memory bound.** proposal.md now names D5a, the footer/page/decode budgets and the caller contract. **Resolved.** The round-2 non-blocking notes are also addressed: the D9 tautology was dropped, `Binary.length()` is checked before the string is built, and the README carries the `isLimitError`, `withPermit` and column-order notes.
- **(g1) allow-list matches the reader.**
  - `Encoding.java:61-240`: PLAIN and PLAIN_DICTIONARY build dictionaries through `PLAIN.initDictionary`.
  - RLE_DICTIONARY and PLAIN_DICTIONARY values go to `DictionaryValuesReader`.
  - RLE values exist only for BOOLEAN (`getMaxLevel` throws otherwise, `:254-259`).
  - RLE levels at max level 0 return `ZeroIntegerValuesReader` (`:117-119`).
  - BIT_PACKED is `ByteBitPackingValuesReader`. DELTA_* and BYTE_STREAM_SPLIT are the excluded readers.
  - Sound.
- **(g2) target allocation and bound.**
  - `RunLengthBitPackingHybridDecoder.java:89-97` does `new int[numGroups*8]` and `new byte[numGroups*bitWidth]` before reading. An RLE run allocates nothing.
  - (f) bounds the page value count by the remaining value budget (at most 750k).
  - With bitWidth <= 32, a run allowed by the "<= value count rounded up to 8" rule allocates at most about 3 MB.
  - Valid writers' runs never exceed that bound. The `Long` arithmetic avoids the int overflow.
- **Page layouts, checked against `ColumnReaderBase.java:634-720`.**
  - v1: `bytes.toInputStream()` is read in order: rep levels, then def levels, each through `RunLengthBitPackingHybridValuesReader.initFromPage` (4-byte LE length, `:41-44`) only when that max level is > 0. Then the values.
  - v2: levels are separate BytesInputs decoded by `newRLEIterator` with no length prefix (`:711-720`). The data is `page.getData()`.
  - Dictionary indices: one bit-width byte, then the hybrid stream to the end of the page (`DictionaryValuesReader.java:50-58`).
  - D6(g2) states all of this correctly except RLE booleans in v2 data. See CR4.
- **Forged fixtures can be produced.**
  - The delta column needs no forging, because pyarrow `column_encoding` writes it.
  - In-place varint patches are feasible if the patch keeps the field's byte length. See the non-blocking notes.
- **Ticket and brief coverage.**
  - Per-format happy and malformed tests, precedence, the envelope, the red-first CSV characterization, the committed generator, the README, no migration and no UI are all covered.
  - No TODO/TBD. Premise spot-checks hold: `JsonValueScan` is `private[connectors]`, `MaxJsonValues` is 750000, `CsvLimits` caps are 50000/300000, `loadCsvRowsFromBytes` and `parseCsvLine` are private in `EngineFileParseOps.scala:95,110`, and parquet-hadoop 1.13.1 is in the coursier cache.

### Verdict: REFUTE

The owner-chosen defence is implemented soundly for the decoder allocation it names. But the design claims more than it covers. The spec says a forged header "is refused before the reader allocates for it", and D6 claims a closed byte budget. parquet-mr 1.13.1 has at least three more allocation sites sized from attacker-controlled header bytes, reachable for the allowed encodings, that (a)-(h) do not reach. The orchestrator asked exactly whether the allow-list plus pre-scan covers every in-data-header allocation, and the answer from the sources is no.

### Change Requests

1. **Footer: bound the column-chunk byte ranges before `readNextRowGroup` (new footer check).**
   - `ParquetFileReader.java:1832-1847` (`ConsecutivePartList.readAll`) allocates `length / maxAllocationSize` buffers of 8 MiB each (`ParquetReadOptions.java:44`) before `f.readFully`. `length` is the sum of footer `ColumnChunkMetaData.getTotalSize()` values (`:978-984`).
   - So a few-KB file whose footer claims a 10 GB compressed chunk allocates about 1,280 x 8 MiB before the EOF.
   - Checks (a)-(d) never look at compressed sizes, and D6's arithmetic only assumes "compressed row-group copy <= 15,728,640".
   - Add a footer check: every chunk's `[getStartingPos, getStartingPos + getTotalSize)` lies inside the input, and each row group's total is <= the input length (hence <= `caps.maxBytes`).
   - Add it to the spec's Bounded-memory requirement, a forged fixture (a patched `total_compressed_size`), a test, and a 5.3 mutation.
2. **Thrift metadata decode is itself an in-data-header allocation. Bound it or account for it.**
   - parquet-mr decodes the footer and every page header with `new TCompactProtocol(new TIOStreamTransport(in))` (`Util.java:344-349`), using the generated readers (`FileMetaData.java:1263-1310`: `new ArrayList<X>(_list.size)`).
   - In the shaded thrift 0.16, `readListBegin` checks only `size >= 0` against an unset container limit, then calls `checkReadBytesAvailable(size * getMinSerializedSize(elemType))`. `getMinSerializedSize` returns **0 for STRUCT** (javap of `TCompactProtocol.getMinSerializedSize`, tableswitch case 12 -> `iconst_0`).
   - So a footer `row_groups`/`schema`/`columns` list header claiming about 2^29 elements makes `new ArrayList(2^29)` (about 2 GB) inside `ParquetFileReader.open`, before any D6 check can run.
   - Lists of i32 or strings, and every `binary` field (`readBinary`: `checkReadBytesAvailable(len)` then `newarray byte`), are bounded only by thrift's default 100 MiB `maxMessageSize` (`TConfiguration` ldc 104857600). That happens per transport, and parquet-mr opens a fresh transport for each page header (`ParquetFileReader.java:1527`).
   - With nearly a full budget of earlier row groups' rows live, a later page header's statistics binary can add a transient ~100 MiB that D6's 386,192,576 B total does not count. The headroom is 16 MB.
   - Revise D6 and the spec to close this. One way, in the ruling's own pre-scan spirit: before `ParquetFileReader.open`, walk the footer's compact-protocol bytes and refuse any list, set or map size, or binary length, larger than the bytes remaining in the footer. Then either walk each chunk's page headers the same way (headers are located from the now-checked chunk ranges of CR1), or count the per-header 100 MiB in the arithmetic and lower `maxDecodedBytes` to fit.
   - Add a forged-footer fixture: an in-place overwrite of a list header with `0xFC` plus a 5-byte varint. Bytes after it may be clobbered, because the allocation precedes them. Add a test and a 5.3 mutation.
   - If the orchestrator judges a Thrift pre-walk to be outside the owner's ruling, that is an escalation question. Leaving it unaddressed while the spec claims "refused before the reader allocates" is not an option.
3. **The (f)/(g) wrapper must rebuild every page from one contiguous byte array. State this, and test it.**
   - **Plain-value length prefixes.** `BinaryPlainValuesReader.java:39-40` and `FixedLenByteArrayPlainValuesReader.java:45` call `in.slice(length)`, with the length taken from a 4-byte in-page prefix or from the footer schema's `type_length`. `MultiBufferInputStream.slice` (`MultiBufferInputStream.java:144-147`) does `ByteBuffer.allocate(length)` **before** its EOF check whenever `length > current.remaining()`.
   - **How a page gets a multi-buffer stream.** A page is multi-buffer whenever it straddles an 8 MiB allocation boundary of the row-group read: `readAsBytesInput` -> `BytesInput.from(sliceBuffers)` -> `ByteBufferInputStream.wrap(list)` (`ParquetFileReader.java:1687-1688`, `ByteBufferInputStream.java:44-49`). With UNCOMPRESSED v1 pages, `decompress` returns the bytes unchanged (`CodecFactory.java:124-126`), and this is reachable inside a 15 MiB object. So a forged PLAIN BINARY length of about 2^31 allocates about 2 GB. Neither (g1) nor (g2) touches it.
   - **A second reason the same step is needed.** Snappy and gzip pages decompress to a read-once `StreamBytesInput` (`CodecFactory.java:122`, `BytesInput.java:265-288`). A pre-scan that reads `page.getBytes()` and passes the original page on leaves the decoder an exhausted stream, and every default pyarrow (snappy) file would then fail.
   - **The fix.** Materialize each page's bytes once (v1 bytes, v2 levels and data) into `BytesInput.from(byte[])`, pre-scan that, and hand the decoder a rebuilt `DataPageV1`/`DataPageV2`, which is a single-buffer stream where `slice` throws EOF without allocating. Alternatively, pre-scan PLAIN BINARY prefixes against the remaining page bytes and refuse a FIXED_LEN `type_length` above the page size.
   - **Test.** A PLAIN BINARY column with a forged length prefix, read through a `private[formats]` option that sets a small `withMaxAllocationInBytes` so the page straddles buffers. Add a 5.3 mutation (pass the original page through) that turns it red.
4. **(g2): name every hybrid stream precisely, and test the v2 layout.**
   - **RLE booleans in v2.** D6(g2) lists "RLE booleans" under v1 only. RLE boolean values in v2 data are also length-prefixed (`initDataReader` -> `RunLengthBitPackingHybridValuesReader.initFromPage` is shared, `ColumnReaderBase.java:698`), and parquet-mr's v2 writer is what emits them.
   - **Max level 0.** State that a v1 level stream (and its 4-byte prefix) exists only when that max level is > 0 (`Encoding.java:117-119`). A scanner that reads a prefix at max level 0 would misparse valid required columns.
   - **v2 fixtures.** D10's fixtures are all pyarrow-default v1 pages, so the v2 path of the pre-scan would ship untested. Add a pyarrow `data_page_version="2.0"` sample (nullable and dictionary columns) to the happy-path fixtures, plus a forged v2 bit-packed run header, and say which stream each g2 fixture forges.

### Non-blocking notes

- **Fixture patching.** Thrift compact fields are zigzag varints, so a "byte patch" must keep each field's byte length or rewrite offsets.
  - For (e), either use an honest page of at least 1 MiB (a 4-byte varint, patchable up to about 134M) or run the test with a small `Caps`.
  - For (f), an honest dictionary of at least 8,192 entries gives a 3-byte varint, patchable to 1,048,575, which is over 750k.
  - Run-header forgeries can overwrite the bytes after the header in place.
  - Write this in the generator's README so the reproduction is mechanical.
- **Uncompressed v2 pages.** `ColumnChunkPageReadStore.java:174-176` returns uncompressed v2 pages without calling `decompress`. That is harmless, because no allocation happens, but (e)'s running total then omits those bytes. The decode backstop (h) covers them, and the design could say so.
- **Out-of-range dictionary indices and bit widths above 32** throw ordinary exceptions (index out of bounds), which the NonFatal-to-curated path handles. Worth one malformed-Parquet test.
