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

CI's image job reads `types_snappy`, `types_zstd` and, since the last commit of this change, `types_lz4`, the codec that
needs `lz4-java`. It is also guarded by `ParquetRowsSpec` and `TransitiveJarLinkageSpec`.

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

## After merging main (HEL-609 with V176, HEL-2275 with V177)

The sections above were measured on `b33dbbdbf`. `main` (`43f1d4a9e`) was then merged once (`c88c3fc44`, no conflict),
and `b596d5c6a` added the CI read. The following was repeated on `b596d5c6a`.

**Does the merged code use anything Spark brought?**

- `sbt Test/compile` passes: main compiles against the compile classpath, which has none of the removed libraries.
- `jdeps` over the new jar, same filter as in `libraries.md`: 3,981 lost references before and after the merge, none new,
  none from `com.helio`.
- The lines the merge added under `backend/src` import nothing from a removed library, load no class by name and name no
  removed package in a string. The one import of a removed package anywhere, `scala.reflect.runtime` in
  `PatchSetPreviewOutputContextSpec`, was on the base already and is test code (a test dependency brings it).
- `SparkJobSubmitter`, `SparkStaticDataset` and `Lz4CodecSpec`: only in the live spec `rls-privileged-bypass`, which this
  change's delta rewrites at archive. The first D7 command prints the same lines as before.

**Image and jar** (image built from a clean detached worktree; lane database dropped and recreated first)

| | before (`187364658`) | merged (`b596d5c6a`) |
| --- | --- | --- |
| image, unpacked | 923 MB | 637 MB |
| image, gzipped | 376 MB | 238 MB |
| backend jar | 329 MB | 182 MB |
| shipped libraries | 252 | 136 |
| osv-scanner findings | 0 | 0 |

The image, run as built (its entrypoint, no added flag, host network, placeholder settings), was healthy 3.0 s after
`docker run` on an empty database, having applied the migrations up to V177.

**Parquet** (`raw/parquet-merged.txt`): the CI step's own command on this image reads `types_snappy`, `types_zstd` and
`types_lz4` with `rows=3`; none and `LZ4_RAW` read too and brotli is refused. The merged jar's child decodes none,
snappy, zstd, LZ4, `LZ4_RAW` and brotli byte for byte as the base jar did.

**Source types** (`raw/source-runs-merged.txt`): the same runs against the image give the same results, plus HEL-609's
path on an incremental webhook source with a row key and repeated-delivery skipping: three deliveries answered 200, one
row replaced, one repeated delivery left out, two rows read by the run. No class-loading error in the server log.

**Full suite** on `b596d5c6a`, 6 shards through `gate-run.sh` (`merged-shard-0` to `-5`): 16,839 succeeded, 0 failed,
27 canceled, 1,582 suites.

The process probe (D3) was not repeated: the merge changes no library.

## After CI: scala-reflect (`7e2432ff4`)

CI e2e leg 3's backend shut itself down listing Outputs: `scala-reflect` had shipped only through Spark, and no spec could
see it (`libraries.md`). Everything above that says 136 libraries or gives sizes was measured before this fix.

| | before (`187364658`) | final (`7e2432ff4`) |
| --- | --- | --- |
| image, unpacked | 923 MB | 644 MB |
| image, gzipped | 376 MB | 241 MB |
| backend jar | 329 MB | 186 MB |
| shipped libraries | 252 | 137 |
| osv-scanner findings | 0 | 0 |

- **Red and green on the packaged jar:** the same requests, `GET /api/pipelines/:id/outputs` last: the server process
  exits (`scala-reflect-repro-red.txt`), and answers 200 on the rebuilt jar (`raw/repro-green.txt`).
- **Specs run against the packaged jar** (`raw/jar-specs.txt`): the jar first on the class path, the compiled specs, and
  only the test libraries that are not in the jar. 754 suites (every `com.helio.api` spec, and the connector, webhook,
  OAuth, SQL, Parquet, email, storage and Claude specs outside it): 7,493 passed, 0 failed, 9 canceled. They use loopback
  fakes, so BigQuery, Snowflake, S3, GCS, Google Sheets, REST with both OAuth grants, PostgreSQL and MySQL sources, plain
  and signed webhooks, the Parquet child, Resend and the Claude transport run with the jar's libraries.
- **Google storage uploads on the built image** (`raw/source-runs-gcs-uploads.txt`, `raw/fake-gcs-requests.txt`): CSV,
  text, PDF and image uploaded to and read from a fake GCS with a fake metadata server, through the real client.
- **CI e2e leg 3** (`raw/e2e-leg3.txt`): its 21 spec files against the packaged jar, started by
  `scripts/e2e-backend.sh lane-start` (its `SBT_CMD` pointing at the jar), Vite dev server pinned to the lane's ports:
  95 passed; no class-loading error in the backend log.

Not run anywhere against the jar: the `services`, `domain` and `infrastructure` specs outside the families above (they
run in the full suite on the test class path), and anything that needs a live provider: real Google, Amazon, Snowflake,
Twitch, Resend or Anthropic endpoints, and the Cloud SQL connector.

**Full suite** on `7e2432ff4` (`final-full-suite`, `gate-run.sh`): 16,840 succeeded, **1 failed**, 27 canceled, 1,583
suites. The failure is `WideRowRunSameHashSpec` "control: the same run and read over ordinary values", a CPU-time budget:
710 ms against a 720 ms hashed-map baseline, on a machine with a load average near 7. The same case measured 150-270 ms in
this ticket's earlier full runs, and alone on the same commit 210 ms, within its allowance (`final-widerow-alone`, which
also reruns `ServerClasspathLinkageSpec`). The suite was not rerun whole.

## After merging HEL-2316 (`978955f6b`)

`main` (`fc4b7531a`, editing the settings of a saved Google Cloud Storage or S3 source) merged with no conflict.

- Main and test compile; `ServerClasspathLinkageSpec` passes (2 of 2). The second D7 command prints nothing and the first
  prints the same lines as before; the new code imports no Spark.
- Image rebuilt from a clean detached worktree (644 MB, jar 186 MB), run as built on an empty database:
  - a pipeline's Outputs list answers 200 and the server stays up;
  - HEL-2316's path, on an `s3` and a `gcs` source with placeholder keys and the cloud hosts pointed at an unused loopback
    address: `PATCH` of `objectKey` and of `rowCap` answer 200 with the read's error (S3: the egress guard; Cloud
    Storage: no token), `PATCH` of `bucket` answers 400 "cannot be changed". No class-loading error in the log. A
    successful re-read needs a live provider; `ObjectSourceConfigEditRoutesSpec` covers it with fakes.

### Full suite

`merged2-full-suite` on `978955f6b` (`gate-run.sh`): 16,871 succeeded, **1 failed**, 27 canceled, 1,590 suites. The
failure is in HEL-2316's new spec, `S3ObjectSourceConfigEditSpec` "should be what creating the edited source reads, for
one file, a prefix and newest": the two object reads of a prefix were recorded as `p/b.csv, p/a.csv` for the edit and the
other way round for the create. `ObjectUnionRead.groups` starts the reads of a group together (`Future.sequence` over
`session.read`) and the fake records keys in the order the requests arrive, while the spec compares the lists with order.
That race is in code and tests this change does not touch. Alone on the same commit the spec passes, 10 of 10
(`merged2-s3edit-alone`). The suite was not rerun whole, and nothing was changed.

### Peak memory, for the first deploy

Method: one runtime image (the final one); for the base run its jar is mounted over the final one and given the base
image's flags. `docker run --cpus 1 -m 3g`, Cloud Storage uploads against a fake GCS and metadata server, an empty lane
database per run. Memory is the container's cgroup, read inside it: `memory.current`, `anon` from `memory.stat`, and
`memory.peak` (both include page cache; `anon` does not). "After start" is 30 s after healthy. "After runs" is three
passes of the same ten source-type runs (four of them uploads to and reads from the fake GCS), then one Parquet child
(`ParquetChildMain`, the server's child flags, 2,000 rows) started in the container. Three readings per jar, alternating;
all 30 runs answered 200 in every reading. MiB, middle of three (range):

| | base jar (Spark) | final jar |
| --- | --- | --- |
| after start: anon | 630 (628-633) | 541 (540-545) |
| after start: current | 637 (634-639) | 551 (546-557) |
| peak up to 30 s after healthy | 643 (640-645) | 553 (552-557) |
| after runs: anon | 748 (748-751) | 681 (680-682) |
| peak over the runs | 851 (851-864) | 782 (780-790) |

So about 70 MiB less at the peak and 90 MiB less after start, far inside 3 GiB. This is minutes of light load on this
desktop's CPU limited to one core, not Cloud Run, and it says nothing about the hours after a deploy: without Spark's
30-minute forced collection the resting level may creep higher than these figures.

Earlier readings, other methods: HEL-2303 (host RSS of the jar, local uploads, 1 CPU, middle of 9 and of 4) measured
657 against 610 MB after start and 749 against 707 MB after 40 runs; the final review measured 699 MiB after its runs on
the final image (`docker stats`).

## For the PR: watch on the first deploy

Plain-text multi-line records in the log; `ClassNotFoundException` / `NoClassDefFoundError`; start-up time; the first
Parquet read from object storage; memory over the first hours (it may level off higher without the forced collections).
