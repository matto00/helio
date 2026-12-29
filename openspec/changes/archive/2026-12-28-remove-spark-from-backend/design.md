## Context

`ApiRoutes` takes a `SparkJobSubmitter` and ignores it; `Main` starts its session in the background at boot. Every run goes through `InProcessPipelineEngine`. Measurements and the trial are in HEL-2303's report (on c0708b141); this change re-measures on its own base.

A green compile proves little: the risk is what Spark brought or did without anyone asking for it. So D1 to D3 list those effects, and the tasks prove each on the packaged jar, before and after.

## Decisions

**D1. Libraries.** Shipped set: 252 to 137 (the trial's 134 plus `jul-to-slf4j`, `lz4-java` and `scala-reflect`).

- Added after CI found the server shutting down on an Outputs list: `org.scala-lang:scala-reflect`, which Slick needs at run time (the byte code verifier loads its types with `slick.lifted.ShapedValue`) and which only Spark shipped. `evidence/libraries.md` says why the first analysis missed it; `ServerClasspathLinkageSpec` guards it.

- Added as direct dependencies, at the versions shipped today: `hadoop-client-api` and `hadoop-client-runtime` 3.3.4 (parquet-hadoop needs both at run time and does not declare them), `at.yawk.lz4:lz4-java` 1.11.4 (Hadoop's `Lz4Codec` loads it to read Parquet's `LZ4` codec; the design review found that without it a file that reads today is refused as "not a valid Parquet file", with every existing test green), `jul-to-slf4j` 2.0.7 (D2).
- `zstd-jni` is held at 1.5.5-4 in `dependencyOverrides`. Parquet alone resolves 1.5.0-1, an older native library than the one shipped today.
- `parquet-hadoop` stays at 1.13.1; its comment no longer says to track Spark. Its `commons-pool` exclusion stays (not used by the read path), so nothing new ships.
- Any other library that changes version or disappears and is not Spark's own is explained in `evidence/libraries.md`, from the two SBOMs.

**The 33 pins.** Rule: a pin stays only if the after-SBOM contains its artifact. Expected from the trial, to be confirmed by the after-SBOM:

| Stay (10) | Why |
| --- | --- |
| jackson-core, -databind, -annotations, -datatype-jsr310, -dataformat-toml | logback encoder, Google libraries, Flyway |
| grpc-netty-shaded, protobuf-java, guava | Google Cloud libraries |
| aircompressor, snappy-java | Parquet |

| Go (23) | Why |
| --- | --- |
| jackson-module-scala; netty (12); ivy; commons-lang3; log4j (3); org.lz4 lz4-java; zookeeper, zookeeper-jute; commons-compress | only Spark's tree uses them |
| at.yawk.lz4 lz4-java | becomes a direct dependency at the same version, with its advisory reason |

With `zstd-jni` that makes 11. A pin whose artifact resolves again later would need its advisory reason back; git keeps it, and CI scans the SBOM on every PR. For each pin that stays, the scan must report nothing.

**D2. Keep the logging bridge.** `org.apache.spark.internal.Logging` installs `SLF4JBridgeHandler` when Spark first logs (seen in its byte code). So today every `java.util.logging` record after boot (Cloud SQL connector, gRPC and Google libraries, the PostgreSQL driver) goes through logback: one JSON line with a severity, through our log filters. Without Spark the JDK's console handler would write them to stderr as plain two-line text. That is a change in production logs nobody asked for. A small `JulBridge` object in `com.helio.logging` does what Spark did (remove the root handlers, install the bridge once), and `Main` calls it where it used to start Spark. Rejected: installing it first thing in `main`. Better perhaps, but not what happens today.

Apache Commons Logging needs nothing: `commons-logging` 1.3.3 finds SLF4J by itself, so losing `jcl-over-slf4j` keeps those records in logback. The jar probe confirms it.

**D3. Other process-wide effects of Spark's boot.** Compared on both jars by one small probe class that first boots `com.helio.app.Main` in its own JVM against the private database, waits until it is healthy (and, on the base jar, until Spark's session is up), then reads: `java.util.logging` root handlers; the Commons Logging implementation; names of system properties; the URL stream handler for `hdfs:`; default uncaught-exception handler; security providers; default XML factories; plus the `META-INF/services` files of both jars. Control: the base run must show `SLF4JBridgeHandler` on the root logger; otherwise the probe saw nothing and does not count. The probe also logs one `java.util.logging` warning, so both log lines can be compared. Every difference is either explained as unused or kept by this change.

One effect the probe cannot see is dropped knowingly: Spark's `ContextCleaner` forces a full garbage collection every 30 minutes. The heap stays capped at 1,536 MB of the 3 GB container either way, so nothing replaces it.

**D4. Start-up flags.** The server gets none: the Dockerfile, `Compile / run / javaOptions` and `isolatedBackend.ts` drop them all, the local heap cap stays. HEL-2303's trial booted without any. The Parquet child JVM never had them. Condition: the built image starts, reaches healthy, runs pipelines and reads Parquet without them. If it does not, the flag that is needed stays, with its reason. Tests keep `java.lang` and `java.util` open, because specs reach into the JDK; the comment names the specs.

**D5. `TransitiveJarLinkageSpec`** keeps its name and place. The aircompressor half drives `Lz4RawCodec` from parquet-hadoop (its only compiled-in aircompressor user on the read path; check its byte code) and asserts the jar is >= 2.0.3. It must go red when the pin is removed. The ZooKeeper half has no subject left.

**D6. Tests that go.** `SparkJobSubmitterSpec`, `SparkJobSubmitterSubmitSpec` and the ZooKeeper cases, listed in `removed-tests.json` as behaviour removed. Two cases touch things that stay and are covered elsewhere: fractional widening in inference (`SchemaInferenceEngineWideningSpec`) and join naming (`JoinColumnNamingSpec`, `JoinColumnCollisionSpec`). The executor confirms both with a deliberate fault; if one is not covered, that part moves. `Lz4CodecSpec` guards a library that stays, so it is replaced, not dropped: its version check moves to `TransitiveJarLinkageSpec`, and a small `LZ4` file joins the fixtures that `ParquetRowsSpec` reads. It is written with parquet-hadoop, not with the pyarrow script (which may write `LZ4_RAW` when asked for `lz4`); the codec is checked in the file's footer, and `hel578/README.md` says how it was made. That case must be red without `lz4-java`. An `LZ4_RAW` file joins too, since it is the aircompressor path.

**D7. What may still say "Spark".** V106 and V135 (applied migrations); the package name `com.helio.spark`, which the ticket leaves alone: in main it holds only `PipelineRunCache`, in tests `PipelineRunCacheSpec` and `TransitiveJarLinkageSpec`, plus the imports and weight rows that name it, and a README that says so; the new requirement that no Spark ships, and this change's reason in `build.sbt`; archived changes; dated design records in `docs/superpowers/`; the frozen `hel904-real-dump.sql` fixture. Nothing else. The check:

```bash
git grep -in spark -- . ':!openspec/changes' ':!docs/superpowers' ':!frontend' \
  ':!backend/src/test/resources/db/fixtures/hel904-real-dump.sql' | grep -viE 'sparkline|com\.helio\.spark'
git grep -nE 'SparkJobSubmitter|SparkStaticDataset|Lz4CodecSpec' -- . ':!openspec/changes' ':!docs/superpowers'
```

The second command must print nothing (the first hides stale weight rows). Every line the first prints is one of the above, or the local `spark` value (a sparkline) in `OutputHistoryRoutesSpec`. Sparkline code in `frontend/` is unrelated.

Repository methods Spark shared with the real run path stay; only their comments change. A method with no caller left in main or tests is deleted.

**D8. Dependabot.** Its Spark major rule goes. No hold on `zstd-jni`, `hadoop-client-*` or `parquet-hadoop`: an update that breaks reading fails the Parquet specs and CI's read in the built image.

**D9. Memory.** Nothing is tuned. Comments that explain a number by Spark are checked; the numbers stand.

## Risks

- *A library loaded by name is missing only in production.* Covered by D1 to D3, a boot of the packaged jar on a private database, runs over every source type that can be faked, and the Parquet samples read by both jars with equal output. Not testable here: live Google and Amazon storage, the Cloud SQL connector.
- *Merge conflicts* with HEL-609 and HEL-2275, which edit `ApiRoutes`, `Main` and shared test files: edits there only remove the Spark argument and import.
- *First deploy:* watch for plain-text multi-line records in the log, `ClassNotFoundException` or `NoClassDefFoundError`, the start-up time, the first Parquet read, and memory over the first hours: it may level off higher than before without the forced collections.
- Rolling back is a normal revert: no migration, no stored data.

## Gate-Chain Implications Checklist

One script of the commit hook changes: `scripts/check-dependabot-groups.selftest.mjs`. One case's example group names Parquet instead of Spark. No hook file, rule or other gate script changes. Written at delivery, after the delivery check asked for it.

- **What does it execute?** `node scripts/check-dependabot-groups.selftest.mjs`: in-memory configurations through the checker's functions. No subprocess, no git.
- **What environment does it inherit, and from where?** The hook's, as every step does. It reads no environment variable.
- **Does it write anything outside its own sandbox?** No. It writes nothing at all.
- **Does it behave differently from a linked worktree than from a main checkout?** No. It reads no file besides its own modules. It passed `test-gate-in-isolation.sh` under this ticket.
- **What happens on its first run?** Nothing special: the case still fails for the reason it asserts, and the self-test passes.
