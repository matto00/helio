## Context

**Advisories (osv.dev API, read 2026-11-26 by the orchestrator; the executor re-reads them).**
- GHSA-vx9q-rhv9-3jvg / CVE-2025-67721: aircompressor's Java Snappy and LZ4 decompressors can leak data from a reused
  output buffer. `io.airlift:aircompressor` fixed in **2.0.3** (`aircompressor-v3` in 3.4). No 0.x fix.
- GHSA-7286-pgfv-vxvh / CVE-2023-44981 (SASL quorum-peer auth bypass): fixed 3.7.2 / 3.8.3 / 3.9.1.
- GHSA-r978-9m6m-6gm6 / CVE-2024-23944 (persistent-watcher info disclosure): fixed 3.8.4 / 3.9.2; 3.6.0..3.7.2 affected.
- OSV `query` by version: zookeeper 3.8.4 / 3.8.5 / 3.9.2 / 3.9.4 each carry *other* advisories (GHSA-7xrh-hqfc-g7qr,
  GHSA-crhr-qqj8-rpxc, ...); **3.8.6**, 3.8.8 and 3.9.7 report none. aircompressor 2.0.3 reports none.

**Dependency path (from the tree).** `backend/build.sbt` pulls `spark-core`/`spark-sql` 3.5.9. `spark-parent_2.13:3.5.9`
pins `orc.version` 1.9.8, `curator.version` 2.13.0, `zookeeper.version` 3.6.3. `orc-1.9.8.pom` (and 1.9.9, the last
1.9.x) pins `aircompressor` 0.27 -- there is no ORC 1.9 release on a fixed aircompressor, so the fix is an override.

**HEL-452's aircompressor reason re-checked -- it is false.** It said 2.0.3 has "an API-breaking change to the
decompressor interface". Measured: `javap -protected` over all 124 classes of `aircompressor-0.27.jar` and
`aircompressor-2.0.3.jar` gives identical output (0 diff lines); both have the same class list; 2.0.3 is class-file
major 52 (Java 8), from the `release-2.x` branch. `orc-core-1.9.8.jar` references `io/airlift` only from
`AircompressorCodec`, `SnappyCodec` and `WriterImpl`.

**ZooKeeper reachability re-checked (tree at 014317f53).** `application.conf` `spark.masterUrl = "local[*]"`,
overridable by `SPARK_MASTER_URL`; `grep SPARK_MASTER infra .github/workflows Dockerfile` finds nothing, so prod runs
local mode. The executor must confirm this and that `spark.deploy.recoveryMode` is set nowhere (ZooKeeper is used only
by Spark's standalone-Master recovery / leader election). This is recorded as evidence even though we upgrade.

## Goals / Non-Goals

**Goals:** zero suppressions needed; CI `security` green; `sbt testFull` green; each upgraded jar proven to link with
its Spark-line consumer; an unsuppressed scan recorded red (before) and green (after).

**Non-Goals:** Spark upgrade; CI workflow edits; any other dependency; files of sibling lanes HEL-1013/HEL-1542.

## Decisions

**D1 -- aircompressor: `dependencyOverrides += "io.airlift" % "aircompressor" % "2.0.3"`.** The only fixed version;
API-identical (above). Alternative (extend the suppression) rejected: its stated reason is false.

**D2 -- ZooKeeper: override `zookeeper` and `zookeeper-jute` to 3.8.6.** Lowest OSV-clean version; 3.8 is the nearest
line to Spark's 3.6.3 (smallest behavior delta), same rationale as HEL-1367 D1 (minimal fixed version). 3.9.7 is the
alternative if 3.8.6 fails to link or drags in a flagged transitive; record why if chosen. Pin both artifacts so
client and jute never diverge.

**D3 -- measure the classpath delta.** Before/after `show Compile/dependencyClasspath` (or `dependencyTree`) for
`backend`: report every module that appears, disappears or changes version. ZooKeeper 3.8 declares
`logback-core`/`logback-classic` and netty as compile deps; the build already pins logback 1.5.38 and netty
4.1.137.Final, which must still win. Any NEW module, or a downgrade of any existing one, is a stop-and-report.

**D4 -- red/green with the CI scanner.** Use osv-scanner **v2.5.1** (the version ci.yml downloads) and the exact CI
invocation plus the ci.yml CVSS>=7 jq filter. Red (main's SBOM, before any edit): (a) unsuppressed scan with an empty
config lists exactly the advisory ids reported; (b) scan with the current `osv-scanner.toml` + jq filter reports >= 1
failing group (the expired entries no longer suppress). Green (branch SBOM): unsuppressed scan reports zero advisories
and the jq filter reports zero groups. Red output is committed as `.txt` under this change's `evidence/` before any
build.sbt edit.

**D5 -- runtime linkage tests (new `backend/src/test/scala/com/helio/spark/` spec(s), mirroring `Lz4CodecSpec`).**
(a) Round-trip a >= 100 kB payload through ORC's own aircompressor-backed codec for `CompressionKind.LZ4` and
`CompressionKind.SNAPPY` (via the ORC 1.9 API Spark uses, e.g. `OrcCodecPool.getCodec` / `WriterImpl.createCodec`),
and assert `io.airlift.compress` loads from an `aircompressor-2.0.3`-or-newer jar. Calling aircompressor directly is
not enough -- the point is ORC-to-aircompressor binary compatibility. (b) Create, start and close a Curator client
(`CuratorFrameworkFactory.newClient` against an unreachable `127.0.0.1:<closed port>`, short timeouts) and assert no
`LinkageError`, forcing the ZooKeeper handle to be built on the test thread (e.g. `getZookeeperClient.getZooKeeper`
after `start()`) so a background-thread error cannot make it pass vacuously, plus assert the `org.apache.zookeeper` jar
version is the pinned one. Mutation check for each: revert
the matching override, confirm the version assertion goes red, restore.

**D6 -- `osv-scanner.toml` with no entries.** Keep the file (CI passes `--config=osv-scanner.toml`); rewrite the header
to state the HEL-1893 scan (date, scanner version, zero advisories) and keep the "no suppression without a reason"
rule. Executor confirms osv-scanner accepts the comment-only file (exit 0, scan completed).

**D7 -- fallback per advisory.** If an upgrade measurably breaks (link error, test failure attributable to it, a new
flagged transitive with no fix), revert only that override and keep its suppression(s) with a fresh reason written from
the evidence and `ignoreUntil = 2027-02-24` (90 days from 2026-11-26). If an upgrade would need a Spark version change
or any source/API change, stop and escalate -- do not do it.

## Risks / Trade-offs

- **Curator 2.13 on ZooKeeper 3.8.** Spark already pairs curator 2.13 with ZooKeeper 3.6; the 3.6->3.8 client API is
  additive. D5(b) is the guard; the path is not exercised in prod (local mode) so the residual risk is limited to a
  future standalone-HA deployment.
- **Logging stack drift via ZooKeeper's logback deps.** D3 guards it.

## Planner Notes

- Self-approved: version overrides of existing transitive dependencies, not a new external dependency and not an
  architectural change; same mechanism as HEL-452/HEL-1367/HEL-1709.
- Self-approved: removing suppressions whose reasons are false or moot once fixed (HEL-1367 D3 precedent).
- The driver's "no Spark major bump / no API change" limit is binding (D7).
