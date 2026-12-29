# HEL-2309: Remove Spark from the backend

## Description

Owner approved, 2026-12-28, after HEL-2303's report. The server starts Spark at every boot and never uses it: 0 Spark jobs in 288 pipeline runs over 8 server starts. Removing it cuts shipped libraries from 252 to 134 and the compressed image from 376 to 237 MB. Speed and memory barely change.

Owner's production checks: DONE and clean, 2026-12-28. No "Starting job" line in 30 days, with the search proved by "Running Spark version"; SPARK_MASTER_URL is not set.

## Done when

- Spark, `SparkJobSubmitter.scala`, its tests, `docs/spark-setup.md` and `infra/docker-compose.spark.yml` are gone, and nothing refers to them.
- Parquet files still read exactly as today. `hadoop-client-api` and `hadoop-client-runtime` 3.3.4 arrive only through Spark, so declare them directly, and hold `zstd-jni` at 1.5.5-4. Without the second one everything compiles and 23 Parquet tests fail.
- The two Java start-up flags that 25 tests need stay for tests.
- `TransitiveJarLinkageSpec` still guards the library Parquet uses.
- The settings list no longer says `SPARK_MASTER_URL` will be required in production.
- The full backend suite passes, and the built image is measured.

## Leave alone

The engine interface, `PipelineRunCache` (it sits in the Spark folder, but every run uses it), and the two old migrations that mention Spark, because editing them can stop the server from starting.

## Notes

About 95 files, mostly one or two lines each; about 1,000 lines go. This probably settles HEL-841 and HEL-1460: check both. HEL-238 plans a hosted Spark service, which would not use this code.

origin_kind: followup, origin_ticket: HEL-2303

(Copied from the driver's saved copy of the Linear ticket; this session has no Linear tool.)
