## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: 014317f538d3ec10f0394407f2c36d7e8e4fb7d4 (branch task/osv-suppressions-reverify/HEL-1893; the only
change is the untracked change dir). Skeptic scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1893/skeptic/`.

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/osv-suppressions-reverify/HEL-1893`.
- **Expiry is real now**: `date -u` = Thu Nov 26 00:39 UTC 2026; `backend/osv-scanner.toml` has three entries with
  `ignoreUntil = 2026-11-26`. So D4's red step (b) can actually go red locally.
- **Advisory ranges** (orchestrator's osv JSON, parsed by me): vx9q: `io.airlift:aircompressor` fixed 2.0.3
  (`aircompressor-v3` fixed 3.4); 7286: fixed 3.7.2 / 3.8.3 / 3.9.1; r978: 3.8.0-<3.8.4, 3.9.0-<3.9.2, 3.6.0..3.7.2
  last_affected. Matches design Context.
- **Fresh OSV `query` (my own calls to api.osv.dev)**: zookeeper 3.8.6 -> [], zookeeper-jute 3.8.6 -> [],
  zookeeper 3.8.5 -> [GHSA-7xrh-hqfc-g7qr, GHSA-crhr-qqj8-rpxc], aircompressor 2.0.3 -> [], aircompressor 0.27 ->
  [GHSA-vx9q-rhv9-3jvg], zookeeper 3.6.3 -> [GHSA-7286-pgfv-vxvh, GHSA-r978-9m6m-6gm6]. So 3.8.6 is the lowest clean
  3.8.x, and the current unsuppressed set is exactly the three suppressed ids. Maven Central metadata lists 3.8.6.
- **Jar provenance**: scratch `ac-0.27.jar` sha256 equals the coursier-cache jar the build resolves;
  `ac-2.0.3.jar` sha1 `d7032ede...` equals Maven Central's published `.sha1`.
- **API identity, re-derived myself**: class lists of both jars identical (124 each, `diff` empty); `javap -protected`
  over all 124 classes: 959 lines each, `diff` empty. 2.0.3 class file magic `cafebabe 0000 0034` = major 52 (Java 8);
  manifest Implementation-Version 2.0.3. HEL-452's "API-breaking" reason is false, as the design says.
- **Pins**: `spark-parent-3.5.9.pom` has `orc.version` 1.9.8, `curator.version` 2.13.0, `zookeeper.version` 3.6.3,
  `parquet.version` 1.13.1; `orc-1.9.8.pom` pins aircompressor 0.27. An override is the only route without a Spark change.
- **ORC test feasibility (D5a)**: `orc-core-1.9.8.jar` has `OrcCodecPool.getCodec(CompressionKind)` and
  `AircompressorCodec.compress/decompress` public — the planned test is implementable on the ORC API Spark uses.
- **ZooKeeper 3.8.6 transitives (D3 risk)**: its pom's compile deps are zookeeper-jute, audience-annotations,
  netty-handler, netty-transport-native-epoll, slf4j-api, logback-core/classic, commons-io (parent pins logback
  1.3.15, netty 4.1.130). The build already pins logback-classic 1.5.38 and the netty family 4.1.137.Final, so D3's
  before/after classpath diff with stop-on-new-module/downgrade is the right guard and is planned.
- **ZooKeeper reachability**: `application.conf:147-148` `masterUrl = "local[*]"` / `${?SPARK_MASTER_URL}`;
  `grep SPARK_MASTER|recoveryMode|zookeeper` over infra, .github/workflows, Dockerfile*, backend/src/main hits only
  that application.conf comment line. Consistent with the design; task 4.3 re-records it.
- **CI invocation**: ci.yml installs osv-scanner v2.5.1 and runs `scan --sbom=target/sbom.cdx.json
  --config=osv-scanner.toml --format=json` + a CVSS>=7 jq filter — D4 mirrors it.
- **AC coverage**: AC1 (check fixed version / upgrade) -> D1/D2, tasks 2.x; AC2 (re-verify ZK path) -> 4.3;
  AC3 (fresh reason, 90 days) -> D7 fallback only, moot if upgrades hold; AC4 (unsuppressed scan, list equals it) ->
  D4/4.2 + spec requirement 3; AC5 (security job, full suite) -> 4.2/5.1 (CI itself is observed at PR time).
  Driver constraint (no Spark bump / API change -> escalate) -> D7/C15. No scope drift; no API/schema contract affected.
- **No placeholders/TBD**; proposal/design/tasks/spec are mutually consistent.

### Verdict: CONFIRM

### Non-blocking notes

- D5(b) Curator test: Curator connects in background threads, so a `LinkageError` thrown there is logged, not raised
  on the test thread. Make the test force the ZooKeeper handle to be constructed synchronously (e.g. call
  `getZookeeperClient.getZooKeeper` after `start()`, or `blockUntilConnected` with a short timeout) so the
  "no LinkageError" assertion cannot pass vacuously. The mutation check in 3.3 only covers the version assertion.
- GHSA-r978 is CVSS 3.1 low-impact (AV:L ... C:L/I:L/A:L), so it would not trip CI's >=7 jq filter by itself; it is
  still in the unsuppressed set, so the "suppressions == unsuppressed scan" rule still requires clearing or listing it.
  The plan handles this; the note is only so the green evidence doesn't rely on the jq filter alone.
- D3: expect `audience-annotations` and possibly `commons-io` to change version through ZooKeeper 3.8.6; an upgrade is
  allowed by D3, a downgrade is a stop. Record them explicitly.
- If the executor falls back to 3.9.7 (D2), re-query OSV for zookeeper-jute 3.9.7 too.
