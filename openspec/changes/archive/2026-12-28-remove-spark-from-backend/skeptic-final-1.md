## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: 06484c526c36bc4fcdfb4d49b0cbce59ebbd1788. Base, resolved live: 43f1d4a9e.

### What I verified (with evidence)

**Production settings, my own probe (nobody had run this).** `proof.md` lists GCS as not run on the packaged jar. I ran `helio-hel2309:after` as built, with `--cpus 1 -m 3g`, `LOG_FORMAT=json`, `HELIO_UPLOADS_BACKEND=gcs` and the lane database. A fake GCS (TLS) and a fake Compute Engine metadata server stood behind the real host names, so sign-in and storage took the code path Cloud Run takes.

- Healthy, and the source client gave the same results as the recorded local-storage runs.
- The fake server saw the metadata token request, then 4 multipart uploads, 8 object reads and 4 downloads (CSV, text, PDF, image). All carried the token and answered 200.
- No `ClassNotFoundException`, `NoClassDefFoundError` or `LinkageError`. After Logback starts, every stdout line is JSON. The one ERROR is the app's own proxy-hop notice, expected without a proxy.
- 699 MiB of 3 GiB used after the runs. `docker stop` ended it at once (exit 143, not OOM).
- Files: `.concertino/scratch/HEL-2309/skeptic/gcs/` in the main checkout.

**Cloud SQL socket factory.** Production no longer uses it: `infra/deploy-backend.sh` line 130 connects to a private address with `sslmode=require`. The missing live test of it is therefore not a release risk.

**What only Spark brought.** I compared both jars entry by entry (name and CRC). Outside our own classes, only four common entries differ: `application.conf`, `Resource$AuthenticationType` and two service files, all explained in `libraries.md`. No library left on the runtime side that the compile-scope SBOM would miss. The files that left are Spark's tree (rocksdb, leveldb, avro, arrow, log4j, servlet and similar).

**Acceptance criteria**

| Ticket line | Evidence |
| --- | --- |
| Spark, its code, tests, doc and compose file gone; nothing refers to them | Both D7 commands, run by me, print only what the design and ticket comment 2 allow, plus live specs that the deltas rewrite |
| Parquet reads as today | hadoop-client pair, `lz4-java` and the `zstd-jni` hold are in `build.sbt`. Without `hadoop-client-runtime` 14 cases fail; without `lz4-java` 2 fail. Six codecs in `ParquetRowsSpec`; CI reads three in the image |
| Two test flags stay | `Test / javaOptions` only. No `--add-opens` in any other tracked file outside change folders |
| `TransitiveJarLinkageSpec` guards Parquet's library | Drives `Lz4RawCodec`; red with aircompressor 0.21 |
| Settings list | `SPARK_MASTER_URL` gone from the skill, `.env.example` and `application.conf` |
| Full suite and image size | See below; 376 MB to 238 MB gzipped, 252 to 136 libraries |

**Full suite.** `gate-run.sh check` answers REUSE at HEAD for all six merged shards. The logs add up to 16,839 passed, 0 failed, 27 canceled, 1,582 suites, as `proof.md` says. Not re-run.

**Archive, tried for real.** In a detached worktree of HEAD, `openspec archive` applied all ten deltas (4 added, 8 modified, 4 removed). The spec diff changes only Spark, ORC and ZooKeeper wording and loses no other text. Afterwards no live spec mentions Spark except the new "ships no Spark" requirement. `openspec validate --specs --strict` (642 of 642), openspec hygiene, spec structure, dependabot and its self-test, test rules, cloud-run-cpu, ci-complete-needs, precommit parity and schema drift all pass on that tree. The worktree is removed.

**Left alone.** No migration changed. `PipelineExecutionBackend` and `PipelineRunCache` change in comments only.

**Logging bridge.** `JulBridge` does what Spark's `Logging` did, at the same point in start-up. Its spec was red both with a stub and with a double install.

No UI change, so no browser check.

### Verdict: CONFIRM

### Non-blocking notes

- PDFBox log lines now carry `"tags":["COMMONS-LOGGING"]`: `commons-logging`'s own SLF4J adapter adds a marker, and `jcl-over-slf4j` passed none. Same line, level and logger otherwise. `proof.md` says only that both write to SLF4J.
- The delta scenario "The built image reads Parquet" names snappy and zstd; CI now reads LZ4 too. True as written, but it could name all three.
- The code commit says 23 pins; 22 go. Use 22 in the squash message and the PR.
