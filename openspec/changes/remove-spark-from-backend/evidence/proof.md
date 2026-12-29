# Proof on the built image and the packaged jar

Base `187364658`, after `b33dbbdbf`. Images built with the repository `Dockerfile` from clean detached worktrees; the
jars compared are the ones copied out of those images. Lane database `helio_hel2309`, placeholder settings, clean
environment (`env -i`).

## Size (`raw/image-size.txt`)

| | before | after |
| --- | --- | --- |
| image, unpacked (`docker image inspect`) | 923 MB | 636 MB |
| image, `docker save` piped through gzip | 376 MB | 237 MB |
| backend jar | 329 MB | 182 MB |
| shipped libraries | 252 | 136 |

## Start-up and flags

The after image's entrypoint has no `--add-opens`, and the after jar boots, runs pipelines and reads Parquet without any.
The base jar started without them dies at boot (`StorageUtils$ ... module java.base does not export sun.nio.ch`), so they
were Spark's. Tests keep `java.lang` and `java.util`: without both, 25 cases fail, all on `java.util`
(`build-red.txt` D). With `java.util` alone those specs pass, so nothing found here needs `java.lang`; it stays as the
ticket asks.

## Process-wide effects of Spark's boot (design D3)

One probe class boots `com.helio.app.Main` in its own JVM, waits until healthy (on base also until Spark's session is
up) and prints process state (`raw/probe-before.txt`, `raw/probe-after.txt`). Control: the base run shows
`SLF4JBridgeHandler` on the root `java.util.logging` logger, so the probe sees what Spark did.

Same on both: root handlers (`SLF4JBridgeHandler` only) and level (`INFO`); the `java.util.logging` warning comes out as one
JSON line with `severity: WARN`; `hdfs:` has no URL handler; no default uncaught-exception handler; security providers;
all seven XML factories.

Differences:

| Difference | Judgement |
| --- | --- |
| Commons Logging factory: `SLF4JLogFactory` (from `jcl-over-slf4j`) before, `Slf4jLogFactory` (built into `commons-logging` 1.3.3) after | both write to SLF4J |
| system property `jetty.git.hash` gone | set by Spark's Jetty, read by nothing of ours |
| Spark's threads gone (scheduler, block manager, heartbeats, `context-cleaner-periodic-gc`, netty RPC) | the point of the change; the 30-minute forced garbage collection goes with the cleaner (design D3, dropped knowingly) |

The boot line "Unable to load native-hadoop library" no longer appears in the server log: only Spark loaded that class at
boot. The other warnings are the same on both jars.

## Parquet: both images and both jars (`raw/parquet-samples.md`)

Each sample goes through `ParquetReadCheck` in both images, and through the production child (`ParquetChildMain`) from
both jars, whose whole decoded JSON is compared byte for byte. None, snappy, gzip, zstd, LZ4, LZ4_RAW, version 1 and 2
pages, delta, 2,000 rows and 500-row LZ4 files read the same; brotli and the encrypted file are refused with the same
exit code and message.

CI's image job reads `types_snappy` and `types_zstd` only. `LZ4`, which needs `lz4-java`, is guarded by `ParquetRowsSpec`
and `TransitiveJarLinkageSpec`.

## Source types on the packaged jar (`raw/source-runs-*.txt`)

One run per source type through the HTTP API, on the base jar (with its image's flags) and the after jar (none). The two
result files are identical once run labels, ids and times are blanked.

| Source | How | Result |
| --- | --- | --- |
| dataset (static rows) | plain, join, compute, aggregate, upsertsource | 200, same rows |
| CSV, text, PDF, image | multipart upload to local storage | 200, same rows |
| webhook | real delivery with an ingest token, then a run | 200, same rows |
| SQL | loopback host | refused by the egress guard, same on both; no run |
| REST | not exercised: the request was rejected for its shape on both | no run |

Not run on the packaged jar: REST, SQL, BigQuery, Snowflake, S3, GCS, Google Sheets, Twitch. The egress guard refuses a
fake server on this machine. Their specs run against fakes in the full suite on the compile classpath, and the `jdeps`
comparison (`libraries.md`) finds no reference from their libraries to anything that left. Live cloud storage and the
Cloud SQL connector cannot be tested here.

## Full backend suite

Once, on `b33dbbdbf`, in 6 shards through `gate-run.sh` (`backend-shard-0` to `-5`): 16,691 tests succeeded, 0 failed,
27 canceled, 1,564 suites.

## D7: what still says "Spark"

The two D7 commands print: this change's comment in `build.sbt`; V106 and V135; `com/helio/spark/README.md`; the local
`spark` value in `OutputHistoryRoutesSpec`; and, until the deltas are applied at archive, the live specs under
`openspec/specs/` that this change modifies. The second command prints nothing outside `openspec/specs/`.

## For the PR: watch on the first deploy

Plain-text multi-line records in the log; `ClassNotFoundException` / `NoClassDefFoundError`; start-up time; the first
Parquet read from object storage; memory over the first hours (it may level off higher without the forced collections).
