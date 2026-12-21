## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 572f9d54a3138c47f324649106d07e102839e8d8 (the planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=feature/object-storage-format-parse/hel-578`.
- **Parquet is already on the classpath (claim confirmed).** `backend/build.sbt:321-334` declares `spark-core`/`spark-sql` 3.5.9 with no parquet or hadoop exclude. The raw probe SBOM (`.concertino/scratch/HEL-578/parquet-probe-evidence/sbom-baseline.cdx.json`) lists `parquet-hadoop/column/common/encoding/format-structures/jackson@1.13.1` and `hadoop-client-api/runtime@3.3.4`. `run-baseline.log` ends `OK .../sample_none.parquet rows=4 parquet-hadoop-jar=...parquet-hadoop-1.13.1.jar`. So no new dependency, and the owner escalation does not trigger. `generateSbom` exists (`backend/build.sbt:29,44`), so task 2.3's before/after proof is runnable.
- **CSV seam (claim confirmed).** `EngineFileParseOps.scala:95-139` holds the private `loadCsvRowsFromBytes`/`parseCsvLine` (HEL-1408 null and padding rules). `csvRowsWithinLimits` (`:87-93`) gates it with `CsvLimits.violation`. `DataSourceCsvSupport.isValidUtf8` is at `services/sources/DataSourceCsvSupport.scala:27`. The `CsvLimits` values (`CsvLimits.scala:17-19`) match the design.
- **JSON selection (claim confirmed).** `SchemaInferenceEngine.fromJson` (`:13-25`) selects array → `JsObject` elements and object → itself. `inferSchemaFromRows` (`:32`) is the HEL-473 facade.
- **Envelope (claim confirmed).** `CreateSourceEnvelope.build` (`:33-48`) forwards `Left(err)` unmodified as `fetchError` with `inferredSchema = None` (`:71-77`). The Right path writes through `dataSourceRepo.upsertInferredSchema` (`:78-80`). The existing `CreateSourceEnvelopeSpec` already runs Flyway and builds a real `DataSourceRepository` (`:85-101`).
- **The `file` transport has no other parse seam (claim confirmed).** `ConnectorTransport.File` (`ConnectorTransport.scala:11`) has no driver. The source kinds (`DataSource.scala`) are Csv/Rest/Sql/Text/Pdf/Dataset/Image, and none of them is a JSON file. The connectors README line 29 says object storage is "documented, not declared".
- **Existing JSON memory guard (NOT in the plan; see CR1).** `SourceReadLimits.scala:18-27,47-51` defines `MaxJsonValues = 750000`, `TooManyValuesMessage` and `estimateParseBytes` (82 bytes per value and key, plus 17/4 × body). `RestRequestIssuer.scala:174-183` counts a large JSON body with `JsonValueScan.count` before decoding it, and refuses the body when the count is over the budget. `JsonValueScan` is `private[connectors]` and takes a `ByteString` (`JsonValueScan.scala:12,20`).
- **Coverage of the ticket and brief.** Tasks cover per-format happy and malformed paths, precedence, the envelope, the README, fixtures with a committed generator, red-first runs, mutations and the 400-line rule. No migration, UI or registry change is planned. No placeholders, TODOs or deferred type decisions.

### Verdict: REFUTE

The design is mostly sound and well grounded. Every claim the orchestrator made checked out against the tree. It fails on the one point the brief singled out: "state how this layer bounds memory … and test the bound". The stated bound does not hold for JSON or Parquet, and the repo already has a measured guard for exactly this case that the plan does not use.

### Change Requests

1. **JSON and NDJSON: bound values, not just bytes. Reuse the existing measured guard.**
   - Design D7 and the Risks bullet ("JSON AST up to ~15 MiB … same order as today's CSV uploads") are wrong.
   - The repo measured spray AST cost at about 82 bytes per value (`SourceReadLimits.estimateParseBytes`). A 15 MiB body such as `[{"a":[0,0,0,…]}]` holds about 7.5M values, which is roughly 600 MB of AST. That is one row and one key, so the planned rows × keys cell check passes it.
   - The REST path refuses such a body before parsing: `JsonValueScan.count(…, MaxJsonValues)` against 750k values (`RestRequestIssuer.scala:176`).
   - Revise D5, D7, the spec's "Bounded memory" requirement and task 3.4:
     - JSON and NDJSON bytes are counted with `JsonValueScan` (widen its visibility, or add an `Array[Byte]` entry point, behaviour-preserving for the REST caller) against `SourceReadLimits.MaxJsonValues` before any parse.
     - Over-budget input gets a curated limits error.
   - Add a test: a small document whose value count is over a test-sized budget, plus a 5.3 mutation that disables the count.
2. **Parquet: the footer check misses nested and highly compressible data.**
   - D6 checks only `sum(rowCount)` and `rowCount × topLevelFieldCount`. A 1-row file with one list column of tens of millions of zeros, or a highly compressible string column, fits in a few KB compressed and passes both checks. Decoding it through `GroupRecordConverter` then materialises GBs.
   - An `OutOfMemoryError` is not `NonFatal`, so D6's "every exception … caught" does not cover this failure.
   - Revise D6, the spec and task 3.5 so that, before decoding:
     - the sum of `ColumnChunkMetaData.getValueCount` (leaf values, repeated values included) is checked against the cell or value cap;
     - the sum of `getTotalUncompressedSize` is checked against a stated decompressed-byte cap, with the number and its rationale in the design.
   - Add a decode-time budget (leaf values and decoded string chars) as a backstop, because footer values are attacker-controlled.
   - Add a generated fixture for each case (one row with a long list, and a compressible wide string) and a 5.3 mutation for each.
3. **D7 contradicts itself on caps and messages; make it unambiguous.**
   - D7 says "CSV uses `CsvLimits.violation`" and also "limit checks take the caps as parameters defaulting to `CsvLimits`". But `CsvLimits.violation` (`CsvLimits.scala:63`) reads the global caps and takes no parameters.
   - D7 says "All violations return one message, `ObjectFormatLimits.message`, naming the format" and also "CSV keeps `CsvLimits.message` verbatim".
   - Pick one design and state it. For example: CSV calls `CsvLimits.scan` and compares against parameter caps. Say which message CSV returns, and how the CSV row-cap and cell-cap tests are built (small parameter caps, or a real 50,001-row fixture).
4. **State the bound the layer cannot enforce: the caller's read.**
   - `parse` takes an `Array[Byte]` that is already on the heap, so the byte-cap check comes after the allocation.
   - The REST path also serialises reads of this size through `LargeReadPermits = 1` and a read budget.
   - Add to the design's Context/Decisions, and to the README paragraph in task 4.1, that callers (HEL-564/568) must cap the object read at the byte cap before materialising it. Also say whether callers must take the large-read permit or budget for parse, and if not, why not.

### Non-blocking notes

- The README names `RestRootSelector.rows` as "the row-shape seam" (README "Format and flattening"). The proposal should say in one line why the JSON branch uses `fromJson`'s selection instead: `RestRootSelector` is `private[connectors]` and keeps non-object elements as rows.
- D9's good-object case goes through the Right path, which writes via `DataSourceRepository`. Either reuse `CreateSourceEnvelopeSpec`'s Flyway-backed setup with the lane DB (C14), or assert the schema equality directly without the envelope. Say which.
- Pin pyarrow at a version without known advisories (it must be ≥ 14.0.1 for CVE-2023-47248), so no scan finding lands in this PR.
- Rejecting unbalanced-quote CSV (multi-line quoted cells) in this layer only is a reasonable self-approval. Record it in the README paragraph so connector authors know this layer is stricter than the upload path.
