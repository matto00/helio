## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at 187364658da9ffd1a4fd872da16bab0d70a5edeb (artifacts uncommitted). No sbt, build or server was run.

### What I verified (with evidence)

- **Parquet LZ4 files read today and would stop reading. The plan misses this.**
  - `parquet-hadoop` 1.13.1 maps codec `LZ4` to `org.apache.hadoop.io.compress.Lz4Codec` (byte code of `CompressionCodecName`).
  - In `hadoop-client-api` 3.3.4, `Lz4Decompressor` calls `net.jpountz.lz4.LZ4Factory`. Neither Hadoop jar contains a `jpountz` class, so it comes from `at.yawk.lz4:lz4-java`, which only Spark brings.
  - I wrote one file per codec with parquet's own writer. I read each with the same calls as `ParquetChildMain.decode`, on the exact library versions, with and without `lz4-java`:

    ```
    [LZ4 with lz4-java 1.11.4, as shipped today]      codec=LZ4      READ OK rows=500
    [LZ4 without lz4-java, as planned]                codec=LZ4      FAILED java.lang.NoClassDefFoundError: net/jpountz/lz4/LZ4Factory
    [LZ4_RAW with lz4-java 1.11.4, as shipped today]  codec=LZ4_RAW  READ OK rows=500
    [LZ4_RAW without lz4-java, as planned]            codec=LZ4_RAW  READ OK rows=500
    ```
  - By reading `ParquetChildMain.classify` and `ParquetRows.parse`: `NoClassDefFoundError` is not "unsupported", so it gives `ExitInvalid`. The user would be told that a valid file "is not a valid Parquet file".
  - No fixture covers this (`hel578/` has none, snappy, gzip, zstd, brotli), so the full suite, the CI image check and the planned sample comparison would all stay green. HEL-2303's report missed it for the same reason.
  - Probe, script and both files: `/home/matt/Development/helio/.concertino/scratch/HEL-2309/lz4probe/`.
- Other Parquet codecs: snappy, zstd and LZ4_RAW resolve to parquet's own classes over snappy-java, zstd-jni and aircompressor, and gzip to a Hadoop codec. LZO and BROTLI name classes that ship neither before nor after.
- D1 pins: 33 overrides counted; the 10/23 split matches `overrides-status.txt`, apart from `lz4-java` above. Among libraries in both trial lists, only `zstd-jni` changed version (1.5.5-4 to 1.5.0-1).
- D2: the byte code of `org.apache.spark.internal.Logging$` does look up `SLF4JBridgeHandler` by name and call it. `commons-logging` 1.3.3 contains `Slf4jLogFactory`. Both claims hold.
- D5: `Lz4RawDecompressor` uses `io.airlift.compress.lz4`, so the replacement test has a real subject.
- D7 methods: the `*Internal` repository methods have callers outside Spark. `SparkBenchmarkSpec` and `PanelQueryExecutor` are absent from the tree, so deleting those two spec directories is right.
- Size and scope fit the ticket; no split is needed.

### Stated selection criterion
"a pin stays only if the after-SBOM contains its artifact" (pins). For what is kept: "Declare what only Spark brought and something still uses".

### Verdict: REFUTE

### Change Requests

1. **Keep `at.yawk.lz4:lz4-java` 1.11.4.** The ticket says "Parquet files still read exactly as today".
   - D1, proposal and tasks 2.1/2.2: declare it as a direct dependency beside the two Hadoop libraries, with the reason (Hadoop's LZ4 codec, used for Parquet's `LZ4`). The `org.lz4` override can still go. Correct the counts (about 136 libraries; pins that go and stay).
   - `specs/backend-dependency-security`: do not remove the lz4-java requirement. Keep its version floor (>= 1.11.4) and no-suppression rule, and replace the Spark codec scenario with a Parquet `LZ4` one. Name `lz4-java` in the new "declares what its Parquet reader needs" requirement and its SBOM scenario.
   - D6: `Lz4CodecSpec` is then not "behaviour removed". Move its version check, and add a small `LZ4` fixture to the existing codec loop in `ParquetRowsSpec`. Show it red without `lz4-java` (task 2.3). Add an `LZ4` file to the both-jars comparison (5.4).
   - Dropping LZ4 reading instead would be a behaviour change and needs the owner's decision.

2. **D3 and tasks 1.2/5.3: say how the probe sees Spark's effects.** As written ("one small probe class" run on the jar), a probe with its own `main` starts neither the server nor Spark. It would then report the same root handlers, properties, URL handler and providers on both jars, and prove nothing. State that on the base jar it reads these after a `SparkSession` was started in the same JVM with `SparkJobSubmitter`'s settings (or after `Main` booted). Use the known difference as the control: the base run must show `SLF4JBridgeHandler` on the root logger, otherwise the probe is invalid.

3. **D7 and task 4.3 contradict the plan's own output.** "Nothing else" may say Spark, but:
   - the new requirement "The backend ships no Spark" puts `org.apache.spark` into a live spec. List it as an exception.
   - `TransitiveJarLinkageSpec` "keeps its name and place", which is package `com.helio.spark`, while D7 says that package holds only `PipelineRunCache`. Move the spec, or say the test package also holds it (and `PipelineRunCacheSpec`). The remaining imports and `test-suite-weights.tsv` rows belong to the same exception.
   - `git grep -i spark` also returns dozens of `sparkline` / `MiniSpark` lines, V115 among them. Give the exact filtered command, so that "only what D7 lists" can be checked.

   The other exceptions (V106, V135, the package name, archived changes, dated design records, the frozen dump) are sound, and with these fixes D7 meets the ticket's "nothing refers to them".

### Non-blocking notes
- The Purpose line of `backend-dependency-security` names ZooKeeper. A delta cannot change it, so edit it by hand in this change.
- `docs/dependency-management.md` mentions Spark in three places (about lines 128, 148 and 346). Line 148 predicts a red sbt PR "against Spark"; reword it, do not only delete the word.
- Pin comments that stay (Jackson, snappy, aircompressor's ORC note) also explain themselves by Spark or ORC.
- Task 5.4 should name the sample files, so equality covers every codec that reads today: none, snappy, gzip, zstd, LZ4, LZ4_RAW, plus version 2 pages.
