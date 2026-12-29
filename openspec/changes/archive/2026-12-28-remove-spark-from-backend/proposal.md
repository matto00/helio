## Why

The backend starts a Spark session at every boot and never runs a job on it (HEL-2303: 0 jobs in 288 runs; the owner's 30-day production log check agrees). It costs 118 shipped libraries, most of the backend's dependency advisories so far, and about 140 MB of compressed image.

## What Changes

- Delete `SparkJobSubmitter`, its boot start in `Main`, the `ApiRoutes` constructor argument, its three specs and their helper, `docs/spark-setup.md`, `infra/docker-compose.spark.yml`, the `spark {}` block in `application.conf`, the `SPARK_*` settings and the Spark rule in `dependabot.yml`.
- `build.sbt`: drop `spark-core` and `spark-sql`, and 22 version pins it no longer needs (the `at.yawk.lz4` pin becomes a direct dependency). Declare what only Spark brought and something still uses: `hadoop-client-api` and `hadoop-client-runtime` 3.3.4 and `lz4-java` 1.11.4 (Parquet), `jul-to-slf4j` 2.0.7 (logging), `scala-reflect` (Slick, at run time). Hold `zstd-jni` at 1.5.5-4.
- Install the `java.util.logging` bridge ourselves at boot. Spark did it as a side effect; without it, records from libraries that log that way would leave the structured log.
- Drop the `--add-opens` flags from the server (Dockerfile, `sbt run`, the isolated backend script). Tests keep the two they need.
- `TransitiveJarLinkageSpec`: keep the aircompressor half, driven through Parquet's own codec; drop the ZooKeeper half. Add `LZ4` and `LZ4_RAW` Parquet fixtures: today nothing tests them.
- Rename the empty `SparkUnsupportedKinds` set to `UnsupportedKinds`; reword comments, docs and specs that describe a Spark path.

Not changed: the engine interface, `PipelineRunCache` and its package, applied migrations, any pipeline or Parquet behaviour, any flag, memory settings.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `backend-dependency-security`: no Spark libraries ship; the ZooKeeper requirement goes; the lz4-java and aircompressor ones name Parquet.
- `structured-json-logging`: records written through `java.util.logging` reach the backend's log.
- `pipeline-join-column-collision`: the Spark-join requirement goes.
- `rls-privileged-bypass`, `pipeline-joinstep-right-source-acl`, `dataset-row-write-api`, `mcp-run-pipeline-step-counts`, `pipeline-run-step-row-counts-persistence`, `pipeline-proposal-apply`, `dependabot-update-grouping`: wording only.
- `spark-query-benchmark` and `spark-query-pushdown` are deleted outright: the code they describe (`SparkBenchmarkSpec`, `PanelQueryExecutor`) left the tree long ago. A delta cannot express an empty capability, so the two directories are removed in this change.

## Impact

`backend/` (build, `Main`, `ApiRoutes`, about 50 test files with one argument less), `Dockerfile`, `helio-mcp/scripts/isolatedBackend.ts`, `.github/dependabot.yml`, docs, specs, comments. No API, schema, migration or front-end change.
