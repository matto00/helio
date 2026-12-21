import sbt.librarymanagement.LibraryManagementCodec.given
import sjsonnew.support.scalajson.unsafe.{Converter, Parser}

ThisBuild / scalaVersion := "2.13.15"

// HEL-1442: local-only explicit max heap for the forked test JVMs and the forked `sbt run` JVM. Without it a
// forked JVM's max heap defaults to 1/4 of physical RAM (16.65 GB on the 62 GB dev box, measured), so several
// concurrent delivery lanes can each grow to it. CI sets `CI`, so this is empty there and the JVM options are
// exactly what they were (CI's own per-JVM heap is the runner's 1/4 of 16 GB, ~4 GB); production is untouched
// because only `Test` and `Compile / run` options use it, never `assembly` or the Dockerfile's runtime flags.
// One-off override: HELIO_TEST_JVM_XMX=<N>m|<N>g. An invalid value fails when `javaOptions` is evaluated (`show`, `testFull`, `run`), never silently uncapped.
def localJvmHeapOptions(env: Map[String, String]): Seq[String] =
  if (env.get("CI").exists(_.nonEmpty)) Seq.empty
  else {
    val heap = env.get("HELIO_TEST_JVM_XMX").filter(_.nonEmpty).getOrElse("3g")
    if (!heap.matches("[1-9][0-9]*[mMgG]")) {
      sys.error(s"HELIO_TEST_JVM_XMX must look like 512m or 3g, got \"$heap\"")
    }
    Seq(s"-Xmx$heap")
  }

// HEL-459: generates a CycloneDX 1.4 SBOM directly from the resolved compile-scope
// classpath's attached `ModuleID`s (Coursier's own resolution result), rather than
// text-parsing `sbt dependencyTree` output the way the archived HEL-452 `osv-scan.py`
// evidence tool did. Reading `ModuleID` off `externalDependencyClasspath` means there is
// no glyph-capture, eviction-row, relocated-coordinate, or version-regex defect class to
// guard against (design.md D2) — every entry here is a coordinate Coursier actually put on
// the classpath. `osv-scanner` (backend/osv-scanner.toml) consumes this file's output.
val generateSbom = taskKey[File]("Generate a CycloneDX 1.4 SBOM from the resolved compile-scope classpath")

// HEL-1450: the safe replacement for `show Test/envVars` / `show Compile/run/envVars` (which print values).
// Prints KEY NAMES only, and fails if Test / envVars is anything other than DevEnv.testEnv. Uncached so a repeat
// run in one sbt session still prints (a cached Unit task is a silent no-op the second time).
val envVarKeys = taskKey[Unit]("Print the key names (never values) of the test and run environments")

envVarKeys := Def.uncached {
  val testEnvNow = (Test / envVars).value
  val runEnvNow = (Compile / run / envVars).value
  println(s"test: ${testEnvNow.keySet.toSeq.sorted.mkString(", ")}")
  println(s"run: ${runEnvNow.keySet.toSeq.sorted.mkString(", ")}")
  DevEnv.testEnvMismatch(testEnvNow).foreach(msg => sys.error(msg))
}

generateSbom := Def.uncached {
  val log = streams.value.log
  val classpath = (Compile / externalDependencyClasspath).value
  val modules = classpath
    .flatMap(_.get(moduleIDStr))
    .map(json => Converter.fromJsonUnsafe[ModuleID](Parser.parseUnsafe(json)))
    .distinct
    .sortBy(m => (m.organization, m.name, m.revision))

  def escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

  val components = modules.map { m =>
    val purl = s"pkg:maven/${escape(m.organization)}/${escape(m.name)}@${escape(m.revision)}"
    s"""    {
       |      "type": "library",
       |      "group": "${escape(m.organization)}",
       |      "name": "${escape(m.name)}",
       |      "version": "${escape(m.revision)}",
       |      "purl": "$purl",
       |      "bom-ref": "$purl"
       |    }""".stripMargin
  }

  val json =
    s"""{
       |  "bomFormat": "CycloneDX",
       |  "specVersion": "1.4",
       |  "version": 1,
       |  "components": [
       |${components.mkString(",\n")}
       |  ]
       |}
       |""".stripMargin

  // sbt 2 moved `target` to target/out/jvm/...; pin the SBOM to backend/target/ where CI reads it.
  val outFile = baseDirectory.value / "target" / "sbom.cdx.json"
  IO.write(outFile, json)
  log.info(s"HEL-459: wrote SBOM with ${modules.size} components to $outFile")
  outFile
}

lazy val root = (project in file("."))
  .settings(
    name := "helio-backend",
    // HEL-536: RewrapConnectorCredentialsJob adds a second top-level `def main` (invoked only via
    // `sbt runMain com.helio.maintenance.RewrapConnectorCredentialsJob`, per docs/secrets-inventory.md's
    // rotation runbook), which makes `sbt run`/`bgRun` ambiguous between it and Main and forces an
    // interactive "Enter number:" prompt — fatal in non-interactive contexts like CI/e2e (`sbt run`
    // hangs/fails with "No main class detected"). Pin `run`'s main class explicitly so `sbt run` keeps
    // launching the server unattended; `runMain <fqcn>` is unaffected and still reaches the job directly.
    Compile / run / mainClass := Some("com.helio.app.Main"),
    assembly / mainClass := Some("com.helio.app.Main"),
    assembly / assemblyJarName := "helio-backend.jar",
    // HEL-1018: sbt 2 relocated `target` to target/out/jvm/...; keep the jar at the path the
    // Dockerfile's `COPY --from=builder` documents.
    assembly / assemblyOutputPath := baseDirectory.value / "target" / "scala-2.13" / "helio-backend.jar",
    assembly / assemblyMergeStrategy := {
      case "reference.conf"                        => MergeStrategy.concat
      case "application.conf"                      => MergeStrategy.concat
      case PathList("META-INF", "services", _*)    => MergeStrategy.concat
      case PathList("META-INF", "MANIFEST.MF")     => MergeStrategy.discard
      case PathList("META-INF", _*)                => MergeStrategy.discard
      case "module-info.class"                     => MergeStrategy.discard
      case x                                       => MergeStrategy.first
    },
    Compile / run / fork := true,
    Test / fork := true,
    // HEL-1450: compile the sbt-free DevEnv object into the test sources too, so DevEnvSpec exercises exactly
    // the code this build runs.
    Test / unmanagedSources += baseDirectory.value / "project" / "DevEnv.scala",
    // HEL-1468: same for the sbt-free ScalaTest summary parser, so ScalaTestSummaryGuardSpec runs the build's code.
    Test / unmanagedSources += baseDirectory.value / "project" / "ScalaTestSummaryGuard.scala",
    // HEL-1468: sbt 2.0.9 can lose a forked test group's result events, so `testOnly`/`testFull`/`test` exit 0 and
    // print "No tests to run" while ScalaTest printed `*** N TESTS FAILED ***`. ScalaTest's own run summary arrives
    // over a separate channel; check it after every test task and fail when it reports failed/aborted tests.
    // `testFull` has its own logger key (sbt sets it to SilentWhenNoTests), so both scopes are wrapped. The guard logs
    // one `[hel1468-guard]` line whenever a ScalaTest summary was present.
    Test / testResultLogger ~= ScalaTestFailureGuard.wrap,
    Test / testFull / testResultLogger ~= ScalaTestFailureGuard.wrap,
    // HEL-1018: sbt 2 flipped the default of `Test / testForkedParallel` from false (sbt 1) to true, which
    // runs the suites *inside* each forked group concurrently -- ~3x faster wall-clock, but it re-creates the
    // exact HEL-924 failure (dozens of EmbeddedPostgres instances at once -> RouteTestTimeout / 50ms-expiry
    // races, e.g. ConnectorCompletionServiceSpec; a concurrent env-map mutation can also poison
    // ConfigImpl$EnvVariablesHolder). Pin the sbt 1 behaviour so suites in a group stay sequential.
    Test / testForkedParallel := false,
    // Spark 3.5.x on Java 17+ requires these JVM flags to access restricted sun.* APIs
    javaOptions ++= Seq(
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
      "--add-opens=java.base/java.lang=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
      "--add-opens=java.base/java.io=ALL-UNNAMED",
      "--add-opens=java.base/java.net=ALL-UNNAMED",
      "--add-opens=java.base/java.nio=ALL-UNNAMED",
      "--add-opens=java.base/java.util=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
      "--add-opens=java.base/jdk.internal.ref=ALL-UNNAMED",
      "--add-opens=java.base/jdk.internal.misc=ALL-UNNAMED",
      "--add-opens=java.nio.channels.spi/sun.nio.ch=ALL-UNNAMED"
    ),
    // HEL-1450: tests no longer read backend/.env at all. Test / envVars is the fixed, committed, test-only map
    // DevEnv.testEnv (the same public CONNECTOR_MASTER_KEY/_ID values CI uses); a forked JVM still inherits the
    // sbt process env. The dev server gets .env minus DevEnv.neverForwardKeys, never overriding a shell-exported
    // key. The sbt server captures its env at start, so after a fresh `export` run `sbt shutdown`. Inspect keys
    // with `sbt envVarKeys`, NEVER `show Test/envVars` or `show Compile/run/envVars`.
    // Uncached: the run env reads a file and sys.env, and caching would serialize real values into sbt's CAS.
    Compile / run / envVars := Def.uncached(
      DevEnv.runEnv(DevEnv.parseDotEnv(baseDirectory.value / ".env"), sys.env)
    ),
    Test / envVars := DevEnv.testEnv,
    // Required for Spark to access internal JDK classes under Java 9+ module system
    Test / javaOptions ++= Seq(
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
      "--add-opens=java.base/java.lang=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
      "--add-opens=java.base/java.io=ALL-UNNAMED",
      "--add-opens=java.base/java.net=ALL-UNNAMED",
      "--add-opens=java.base/java.nio=ALL-UNNAMED",
      "--add-opens=java.base/java.util=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
      "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED"
    ) ++ Def.uncached(localJvmHeapOptions(sys.env)),
    // HEL-924: bound concurrent embedded-postgres instances during `sbt test`.
    //
    // Root cause (probe-confirmed via ~110 repeated `testOnly` runs against every
    // EmbeddedPostgres-backed spec): with `Test / fork := true` and no custom
    // `testGrouping`, sbt puts every test class into ONE forked-JVM group and
    // dispatches suites from that group onto its default thread pool (sized to
    // `Runtime.availableProcessors`). ~110 of this project's ~240 suites each start
    // their own `EmbeddedPostgres` in `beforeAll`/`beforeEach`, so a full run can
    // launch that many real Postgres server processes at once. Under load that
    // saturates CPU/IO enough that unrelated requests blow ScalaTest/Pekko's 1s
    // `RouteTestTimeout` ("Request was neither completed nor rejected within 1
    // second") or hit Postgres-side races (e.g. "must be owner of sequence ..."
    // from a concurrent `TRUNCATE ... RESTART IDENTITY`) — a different suite fails
    // on every run, and each one is clean in isolation. See the HEL-924 PR
    // description for the measured before/after failure rate and wall-clock cost.
    //
    // Fix: split tests into several forked-JVM groups (so each JVM still runs
    // several suites, keeping most of today's parallelism) and cap how many of
    // those JVMs run *concurrently* via `Tags.ForkedTestGroup`, instead of the
    // two extremes the ticket weighed against — collapsing to one full instance
    // (removes contention but serializes ~240 suites, multiplying wall-clock time
    // agents pay on every delivery) or giving every suite a distinct port/data dir
    // (ports are already random per `EmbeddedPostgres.builder().start()`; the
    // actual bottleneck is concurrent CPU/IO/shared-memory load, which per-suite
    // isolation does nothing to cap). Group count and concurrency are both
    // overridable via env vars for machines with a different core count.
    //
    // HEL-1287 (probe-confirmed from CI JUnit timestamps + `show Global/concurrentRestrictions`): sbt's own
    // default restriction `Limit forked-test-group to 1` was never removed, and a tag's limits all apply,
    // so the intended "4 concurrent forked groups" was in practice ONE at a time -- the 8 groups ran back to
    // back (~14.5 min of test execution on a CI runner). The sbt default is now replaced, but ONLY when
    // HEL924_TEST_GROUP_CONCURRENCY is set explicitly (CI sets it); unset keeps today's effective serial default.
    Global / concurrentRestrictions ~= { rules =>
      sys.env.get("HEL924_TEST_GROUP_CONCURRENCY").flatMap(_.toIntOption) match {
        case Some(n) =>
          // Rule is opaque (no extractor); its toString is `Limit forked-test-group to N`.
          rules.filterNot(_.toString.startsWith(s"Limit ${Tags.ForkedTestGroup.name} ")) :+
            Tags.limit(Tags.ForkedTestGroup, n)
        case None => rules
      }
    },
    // HEL-1018 (sbt 2 task caching): sbt 2 caches task results and needs a `JsonFormat` for the result
    // type; `Seq[Tests.Group]` has none, so the build failed to load. Remedy chosen: `Def.uncached(...)`
    // around the (unchanged) body below, so this task is never cached. Declined: (1) `@transient` --
    // that annotates a key *definition*, and `testGrouping` is sbt's own built-in key, so there is
    // nothing of ours to annotate (the error text offers it only for keys we declare); (3) a
    // `given JsonFormat[Seq[Tests.Group]]` -- `Group` wraps a `RunPolicy` holding `ForkOptions`
    // (a type we do not own), and a cached grouping could go stale against `definedTests`, the
    // isolation-critical input of the HEL-924 grouping. The task only builds closures over
    // `definedTests` and is cheap to recompute, so caching buys nothing.
    Test / testGrouping := Def.uncached {
      val groupCount =
        sys.env.get("HEL924_TEST_GROUP_COUNT").flatMap(s => scala.util.Try(s.toInt).toOption).getOrElse(8)
      val baseForkOptions = ForkOptions(
        javaHome = (Test / javaHome).value,
        outputStrategy = (Test / outputStrategy).value,
        bootJars = Vector.empty,
        workingDirectory = Some((Test / baseDirectory).value),
        runJVMOptions = (Test / javaOptions).value.toVector,
        connectInput = false,
        envVars = (Test / envVars).value
      )
      // HEL-1450 wiring guard: the COMPUTED Test / envVars (what every forked group below receives) must be
      // exactly DevEnv.testEnv. Reports KEY NAMES only, never a value or a whole map.
      DevEnv.testEnvMismatch((Test / envVars).value).foreach(msg => sys.error(msg))
      val defined = (Test / definedTests).value
      // HEL-1287: when HELIO_TEST_SHARD_INDEX/COUNT are both set (CI matrix), run only this shard's suites,
      // LPT-packed over test-suite-weights.tsv; every shard's partition is verified exact before any test runs.
      // With neither set (local `sbt testFull`) the hash grouping below is unchanged. Invalid input fails loudly.
      val shardRequest = TestShards.parseEnv(sys.env).fold(msg => sys.error(msg), identity)
      val groups: Seq[(Int, Seq[TestDefinition])] = shardRequest match {
        case None =>
          defined.groupBy(t => java.lang.Math.floorMod(t.name.hashCode, groupCount)).toSeq
        case Some((shardIndex, shardCount)) =>
          val weights = TestShards.loadWeights((Test / baseDirectory).value / "project" / "test-suite-weights.tsv")
          val mine = TestShards
            .select(defined.map(_.name), weights, shardIndex, shardCount)
            .fold(msg => sys.error(msg), identity)
          val byName = defined.map(t => t.name -> t).toMap
          TestShards.groupWithinShard(mine, weights, groupCount).zipWithIndex.map { case (names, idx) =>
            idx -> names.map(byName)
          }
      }
      groups.map { case (idx, tests) =>
        new Tests.Group(name = s"hel924-group-$idx", tests = tests, runPolicy = Tests.SubProcess(baseForkOptions))
      }
    },
    Compile / run / javaOptions ++= Seq(
      "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
      "--add-opens=java.base/java.lang=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
      "--add-opens=java.base/java.io=ALL-UNNAMED",
      "--add-opens=java.base/java.net=ALL-UNNAMED",
      "--add-opens=java.base/java.nio=ALL-UNNAMED",
      "--add-opens=java.base/java.util=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent=ALL-UNNAMED",
      "--add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED",
      "--add-opens=java.base/sun.util.calendar=ALL-UNNAMED"
    ) ++ Def.uncached(localJvmHeapOptions(sys.env)),
    libraryDependencies ++= Seq(
      // HEL-837: `InetAddresses` parses address literals without a DNS lookup (same version as the pin below).
      "com.google.guava" % "guava" % "33.7.2-android",
      "org.apache.pekko" %% "pekko-actor-typed" % "1.1.3",
      "org.apache.pekko" %% "pekko-http" % "1.1.0",
      "org.apache.pekko" %% "pekko-http-spray-json" % "1.1.0",
      "org.apache.pekko" %% "pekko-slf4j" % "1.1.3",
      "org.apache.pekko" %% "pekko-stream" % "1.1.3",
      // HEL-452: 1.5.38 clears the logback-core advisories (GHSA-25qh-j22f-pwp8,
      // GHSA-jhq6-gfmj-v8fx, GHSA-p47f-322f-whfh, GHSA-qqpg-mvqg-649v).
      "ch.qos.logback" % "logback-classic" % "1.5.38",
      // Structured JSON log encoder for Cloud Logging (HEL-115). 7.4 declares
      // Jackson 2.15.2; the Jackson dependencyOverrides pin below forces 2.18.11.
      "net.logstash.logback" % "logstash-logback-encoder" % "7.4",
      // Enables logback <if>/<then>/<else> conditional config in logback.xml
      // (self-contained, no transitive deps).
      "org.codehaus.janino" % "janino" % "3.1.12",
      "com.typesafe.slick" %% "slick" % "3.5.2",
      "com.typesafe.slick" %% "slick-hikaricp" % "3.5.2",
      // HEL-452: 42.7.13 clears GHSA-98qh-xjc8-98pq, GHSA-hq9p-pm7w-8p54, GHSA-j92g-9f8w-j867.
      "org.postgresql" % "postgresql" % "42.7.13",
      "org.flywaydb" % "flyway-core" % "10.20.1",
      "org.flywaydb" % "flyway-database-postgresql" % "10.20.1",
      "org.apache.pekko" %% "pekko-testkit" % "1.1.3" % Test,
      "org.apache.pekko" %% "pekko-http-testkit" % "1.1.0" % Test,
      "org.scalatest" %% "scalatest" % "3.2.19" % Test,
      "org.mockito" % "mockito-core" % "5.12.0" % Test,
      "io.zonky.test" % "embedded-postgres" % "2.0.7" % Test,
      // HEL-371 cycle-2: real JSON Schema (2020-12) validation of a live
      // GET /api/workspace/context response body against
      // schemas/workspace/workspace-context.schema.json — Jackson is already on the
      // classpath (pinned below), this adds only the schema-validation
      // engine itself.
      "com.networknt" % "json-schema-validator" % "1.0.87" % Test,
      "org.apache.pekko" %% "pekko-http-cors" % "1.1.0",
      "com.github.t3hnar" %% "scala-bcrypt" % "4.3.0",
      // HEL-702: RFC 6238 TOTP MFA. java-otp does the one crypto-sensitive
      // piece (HMAC-based code generation) with zero transitive deps;
      // commons-codec supplies RFC 4648 Base32 (the JDK only ships Base64).
      "com.eatthepath" % "java-otp" % "0.4.0",
      "commons-codec" % "commons-codec" % "1.17.1",
      "com.mysql" % "mysql-connector-j" % "8.3.0",
      "com.google.cloud.sql" % "postgres-socket-factory" % "1.21.0",
      // HEL-452: deliberately left at 2.40.1 -- no GCS release in a safe range was
      // established to pull grpc-netty-shaded >= 1.75.0, so those advisories (and
      // protobuf-java's) are cleared by the dependencyOverrides pins below instead
      // (design D2.4a fallback).
      "com.google.cloud" % "google-cloud-storage" % "2.40.1",
      "org.apache.pdfbox" % "pdfbox" % "3.0.3",
      "com.knuddels" % "jtokkit" % "1.1.0",
      // Spark -- compile scope (driver runs in this JVM); exclude Akka/Pekko and logging conflicts
      // HEL-452: 3.5.9 clears GHSA-jwp6-cvj8-fw65 (Spark History Server RCE)
      "org.apache.spark" %% "spark-core" % "3.5.9"
        exclude("org.apache.pekko", "*")
        exclude("com.typesafe.akka", "akka-actor_2.13")
        exclude("com.typesafe.akka", "akka-stream_2.13")
        exclude("com.typesafe.akka", "akka-slf4j_2.13")
        exclude("org.slf4j", "slf4j-log4j12")
        exclude("org.apache.logging.log4j", "log4j-slf4j2-impl"),
      "org.apache.spark" %% "spark-sql" % "3.5.9"
        exclude("org.apache.pekko", "*")
        exclude("com.typesafe.akka", "akka-actor_2.13")
        exclude("com.typesafe.akka", "akka-stream_2.13")
        exclude("com.typesafe.akka", "akka-slf4j_2.13")
        exclude("org.slf4j", "slf4j-log4j12")
        exclude("org.apache.logging.log4j", "log4j-slf4j2-impl"),
      // HEL-578: the Parquet reader, declared on its own because the object-format parse layer reads Parquet in a child
      // JVM and must not stop having it if Spark leaves. TRACK SPARK: keep this equal to the parquet-hadoop version
      // spark-sql 3.5.9 resolves (1.13.1); a different version here would change the jar Spark's own code runs against.
      // The one transitive Spark does not already bring is commons-pool 1.6 (not used by the read path); excluded so the
      // SBOM component set is unchanged.
      "org.apache.parquet" % "parquet-hadoop" % "1.13.1"
        exclude("commons-pool", "commons-pool")
    ),
    // HEL-452: Pin Jackson to a single patched version across all artifacts on the
    // classpath (Spark 3.5.x and logstash-logback-encoder 7.4 both link Jackson).
    // 2.18.9 is the lowest version clearing every advisory in the set — GHSA-5jmj-h7xm-6q6v
    // is fixed only at 2.18.9; the other six (GHSA-r7wm-3cxj-wff9, GHSA-j3rv-43j4-c7qm,
    // GHSA-rmj7-2vxq-3g9f, GHSA-72hv-8253-57qq, GHSA-3pjw-73gf-8qr5, GHSA-hgj6-7826-r7m5)
    // are fixed by 2.18.8. jackson-datatype-jsr310 (pulled in transitively at 2.15.2 via
    // flyway-core) is included here so no Jackson artifact is left outside the pin.
    // HEL-1185: bumped 2.18.9 -> 2.18.10, the lowest version fixing GHSA-q4xh-88c3-wmh7
    // (jackson-databind Duration/XMLGregorianCalendar unbounded number parse DoS, affected
    // [2.14.0, 2.18.10)); it also keeps every advisory above fixed.
    // HEL-1213: bumped 2.18.10 -> 2.18.11, the lowest version fixing GHSA-cxp5-3px4-pw24 and
    // GHSA-wv8q-qhhj-9h54; it also keeps every advisory above fixed.
    dependencyOverrides ++= Seq(
      "com.fasterxml.jackson.core"     % "jackson-core"           % "2.18.11",
      "com.fasterxml.jackson.core"     % "jackson-databind"       % "2.18.11",
      "com.fasterxml.jackson.core"     % "jackson-annotations"    % "2.18.11",
      "com.fasterxml.jackson.module"   %% "jackson-module-scala"  % "2.18.11",
      "com.fasterxml.jackson.datatype" % "jackson-datatype-jsr310" % "2.18.11",
      "com.fasterxml.jackson.dataformat" % "jackson-dataformat-toml" % "2.18.11",
      // HEL-452: netty family pinned to one consistent version (design D2 worked
      // example — 4.1.137.Final is required by GHSA-8c42-7qj2-3j46 on
      // netty-codec-http; it also clears every other netty advisory in the set).
      "io.netty" % "netty-codec"                  % "4.1.137.Final",
      "io.netty" % "netty-codec-http"              % "4.1.137.Final",
      "io.netty" % "netty-codec-http2"             % "4.1.137.Final",
      "io.netty" % "netty-common"                  % "4.1.137.Final",
      "io.netty" % "netty-handler"                 % "4.1.137.Final",
      "io.netty" % "netty-handler-proxy"           % "4.1.137.Final",
      "io.netty" % "netty-transport"               % "4.1.137.Final",
      "io.netty" % "netty-transport-native-epoll"  % "4.1.137.Final",
      "io.netty" % "netty-transport-native-kqueue" % "4.1.137.Final",
      "io.netty" % "netty-transport-native-unix-common" % "4.1.137.Final",
      "io.netty" % "netty-buffer"                  % "4.1.137.Final",
      "io.netty" % "netty-resolver"                % "4.1.137.Final",
      // HEL-452: clears GHSA-prj3-ccx8-p6x4 (MadeYouReset HTTP/2 DDoS) on grpc-netty-shaded's
      // shaded Netty; grpc-netty-shaded itself has no separate advisory once its Netty is
      // patched, so no direct override on the artifact itself is needed.
      "io.grpc" % "grpc-netty-shaded" % "1.75.0",
      // HEL-452: clears GHSA-735f-pc8j-v9w8 (DoS)
      "com.google.protobuf" % "protobuf-java" % "3.25.5",
      // HEL-452: clears GHSA-2jc4-r94c-rp7h (External Entity Reference)
      "org.apache.ivy" % "ivy" % "2.5.2",
      // HEL-452: clears GHSA-j288-q9x7-2f5v (Uncontrolled Recursion)
      "org.apache.commons" % "commons-lang3" % "3.18.0",
      // HEL-452: log4j 2.x pinned to one consistent version. 2.25.5 is required by
      // log4j-api's GHSA-qv9r-c865-cp47; log4j-core and log4j-1.2-api's own advisories
      // are already cleared at 2.25.4, so the family target is the max, 2.25.5.
      "org.apache.logging.log4j" % "log4j-api"      % "2.25.5",
      "org.apache.logging.log4j" % "log4j-core"     % "2.25.5",
      "org.apache.logging.log4j" % "log4j-1.2-api"  % "2.25.5",
      // HEL-452: clears GHSA-vqf4-7m7x-wgfc (out-of-bounds memory / DoS). Central now publishes
      // org.lz4:lz4-java:1.8.1 as a relocation POM to at.yawk.lz4:lz4-java, so this line resolves to the
      // at.yawk.lz4 jar. HEL-1367: the at.yawk.lz4 override below lifts it to 1.11.4, the lowest version
      // that fixes all seven lz4-java advisories OSV reports against 1.8.1: GHSA-mcr4-qmvw-px4g,
      // GHSA-cmp6-m4wj-q63q, GHSA-xx22-p4ch-683r, GHSA-343h-94h5-c4wr, GHSA-4v53-57pg-c464,
      // GHSA-6cx8-rjf8-pr8g and GHSA-gm45-99xc-r7wv (mcr4, 343h and gm45 are first fixed in 1.11.4).
      // org.lz4 has no fix (all are last_affected 1.8.1); at.yawk.lz4 is fixed from 1.11.4.
      "org.lz4" % "lz4-java" % "1.8.1",
      "at.yawk.lz4" % "lz4-java" % "1.11.4",
      // HEL-1893: clears GHSA-vx9q-rhv9-3jvg (aircompressor Snappy/LZ4 decompressors leak a reused output buffer).
      // 2.0.3 is the only fixed version on the 2.x line (ORC 1.9.x pins 0.27). Its protected/public API is
      // identical to 0.27's (javap over all 124 classes, 0 diff lines); TransitiveJarLinkageSpec guards the ORC link.
      "io.airlift" % "aircompressor" % "2.0.3",
      // HEL-1893: clears GHSA-7286-pgfv-vxvh and GHSA-r978-9m6m-6gm6 (Spark pins 3.6.3). 3.8.6 is the lowest 3.8.x
      // with no OSV advisory (3.8.4/3.8.5 carry GHSA-7xrh-hqfc-g7qr, GHSA-crhr-qqj8-rpxc). Both artifacts are pinned
      // so client and jute never diverge; TransitiveJarLinkageSpec guards Spark's Curator 2.13 link.
      "org.apache.zookeeper" % "zookeeper"      % "3.8.6",
      "org.apache.zookeeper" % "zookeeper-jute" % "3.8.6",
      // HEL-1018: under sbt 1 the Test-scope embedded-postgres dependency lifted commons-compress to
      // 1.26.2 on every classpath (sbt 1 unified versions across configurations); sbt 2 resolves
      // Compile on its own and falls back to Spark's 1.23.0 (< 1.26.0, which carries
      // CVE-2024-25710 / CVE-2024-26308). Pin the version the app has been shipping.
      "org.apache.commons" % "commons-compress" % "1.26.2",
      // HEL-1709: guava 33.7.2 clears GHSA-xxph-c9ww-hj94; the -android flavour is kept, as the build resolved
      // 33.3.1-android before this pin.
      "com.google.guava" % "guava" % "33.7.2-android",
      // HEL-1709: snappy-java 1.1.10.9 clears GHSA-gwq9-9ffj-mvrv, GHSA-q233-g92q-qxp6 (both CVSS 7.5; fixed in 1.1.10.9).
      "org.xerial.snappy" % "snappy-java" % "1.1.10.9"
    )
  )
