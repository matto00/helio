## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at 187364658da9ffd1a4fd872da16bab0d70a5edeb (artifacts uncommitted). No sbt, build or server was run.

### What I verified (with evidence)

- **LZ4, re-run by me** on `lz4probe/LZ4.parquet`, with parquet 1.13.1 and Hadoop 3.3.4: without `lz4-java` `FAILED NoClassDefFoundError: net/jpountz/lz4/LZ4Factory`; with 1.11.4 `READ OK rows=500`. `lz4-java` 1.11.4 has only test dependencies, so nothing else ships with it.
- **Libraries.** I read `libs-removed.txt` (118) against every third-party import in `backend/src/main`: apart from the ones D1 keeps, none is used. `jackson-module-scala` could be picked up by the JSON log encoder through module discovery, but no log call passes structured arguments.
- **Pins.** 33 counted in `build.sbt`; D1's 10 and 23 add up and match `overrides-status.txt` (with `lz4-java` now a direct dependency). `osv-scanner.toml` has no suppressions, so none goes stale.
- **Logging.** The byte code of `org.apache.spark.internal.Logging$` removes the root handlers and installs `SLF4JBridgeHandler`. `commons-logging` 1.3.3 selects `Slf4jLogFactory` when no Log4j provider is present. D2 holds.
- **Specs.** I compared each MODIFIED requirement with its current text: only the Spark words change, nothing is lost. Every live spec that names Spark has a delta or is deleted.
- **D7 command.** Run on the current tree: outside `backend/`, it prints only lines that tasks 4.1 and 4.2 cover. No unlisted false positive.
- **Start-up flags.** `--add-opens` is in three tracked files (outside `openspec/changes`): Dockerfile, `build.sbt`, `isolatedBackend.ts`. All three are in the plan.
- **One more effect that exists only through Spark, missing from D3:** see note 1.

### Stated selection criterion
"a pin stays only if the after-SBOM contains its artifact" (pins). For what is kept: "Declare what only Spark brought and something still uses".

### Prior change requests
- skeptic-design-1.md #1: "**Keep `at.yawk.lz4:lz4-java` 1.11.4.** The ticket says "Parquet files still read exactly as today"."
  - "D1, proposal and tasks 2.1/2.2: declare it as a direct dependency beside the two Hadoop libraries, with the reason (Hadoop's LZ4 codec, used for Parquet's `LZ4`). The `org.lz4` override can still go. Correct the counts (about 136 libraries; pins that go and stay)." — RESOLVED (D1 first bullet, "252 to about 136", both pin tables; proposal, `build.sbt` bullet; tasks 2.1/2.2 refer to D1)
  - "`specs/backend-dependency-security`: do not remove the lz4-java requirement. Keep its version floor (>= 1.11.4) and no-suppression rule, and replace the Spark codec scenario with a Parquet `LZ4` one. Name `lz4-java` in the new "declares what its Parquet reader needs" requirement and its SBOM scenario." — RESOLVED (re-added as "Parquet's lz4-java resolves to an advisory-free version" with the same floor, the same suppression rule and a Parquet `LZ4` scenario; named in the new requirement and its SBOM scenario)
  - "D6: `Lz4CodecSpec` is then not "behaviour removed". Move its version check, and add a small `LZ4` fixture to the existing codec loop in `ParquetRowsSpec`. Show it red without `lz4-java` (task 2.3). Add an `LZ4` file to the both-jars comparison (5.4)." — RESOLVED (D6; tasks 2.3, 3.4, 5.4)
  - "Dropping LZ4 reading instead would be a behaviour change and needs the owner's decision." — RESOLVED (does not apply: LZ4 is kept)
- skeptic-design-1.md #2: "**D3 and tasks 1.2/5.3: say how the probe sees Spark's effects.** As written ("one small probe class" run on the jar), a probe with its own `main` starts neither the server nor Spark. It would then report the same root handlers, properties, URL handler and providers on both jars, and prove nothing. State that on the base jar it reads these after a `SparkSession` was started in the same JVM with `SparkJobSubmitter`'s settings (or after `Main` booted). Use the known difference as the control: the base run must show `SLF4JBridgeHandler` on the root logger, otherwise the probe is invalid." — RESOLVED (D3 boots `Main` in the same JVM, waits for Spark's session, and uses that control; task 1.2 says the control must hold)
- skeptic-design-1.md #3: "**D7 and task 4.3 contradict the plan's own output.** "Nothing else" may say Spark, but:"
  - "the new requirement "The backend ships no Spark" puts `org.apache.spark` into a live spec. List it as an exception." — RESOLVED (listed in D7)
  - "`TransitiveJarLinkageSpec` "keeps its name and place", which is package `com.helio.spark`, while D7 says that package holds only `PipelineRunCache`. Move the spec, or say the test package also holds it (and `PipelineRunCacheSpec`). The remaining imports and `test-suite-weights.tsv` rows belong to the same exception." — RESOLVED (D7 names all of them)
  - "`git grep -i spark` also returns dozens of `sparkline` / `MiniSpark` lines, V115 among them. Give the exact filtered command, so that "only what D7 lists" can be checked." — RESOLVED (D7 gives the command and I ran it; one blind spot, note 2)

### Criterion drift
Unchanged. The pin rule is quoted identically, and the "still uses" rule now also covers `lz4-java`.

### Verdict: CONFIRM

### Non-blocking notes
1. **Spark also forces a full garbage collection every 30 minutes.** `SparkContext` starts a `ContextCleaner`, which schedules `System.gc()` (`spark.cleaner.periodicGC.interval`, default `30min`; `spark.cleaner.referenceTracking`, default true; `SparkJobSubmitter` overrides neither). Production keeps the CPU allocated, so the timer runs there today.
   - After the removal, memory on a quiet server can climb further before Java collects by itself. That looks safe: the heap stays capped at 1,536 MB of the 3 GB, and I found nothing in `backend/src/main` that relies on a forced collection. So do not replace it.
   - D3's probe reads one moment and cannot see it, and HEL-2303's memory runs were too short to show it. Add it to D3 as an effect that is knowingly dropped, and to the first-deploy watch list: "memory may level off higher than before".
2. **D7's filter hides leftovers.** `com\.helio\.spark` also drops `test-suite-weights.tsv` rows such as `com.helio.spark.SparkJobSubmitterSpec`, and nothing compiles that file. Also check that `git grep -nE 'SparkJobSubmitter|SparkStaticDataset|Lz4CodecSpec' -- . ':!openspec/changes' ':!docs/superpowers'` prints nothing.
3. **The `LZ4` fixture needs a different writer.** `gen_parquet_fixtures.py` uses pyarrow, which as far as I know writes `LZ4_RAW` when asked for `lz4` (not run here). Such a file would pass without `lz4-java`. Write it with parquet-hadoop, as `lz4probe/P.java` does, check the codec in the file's footer, and say in `hel578/README.md` how it was made.
4. `docs/dependency-management.md`, near line 347, points to "existing suppressions" in `osv-scanner.toml`; there are none. Fix it with the Spark wording in that sentence.
