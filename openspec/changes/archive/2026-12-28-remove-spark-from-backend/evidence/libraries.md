# Libraries, before and after

Before = SBOM of the base `187364658`; after = SBOM of `7e2432ff4` (`sbt generateSbom`, compile classpath), which includes
the merge of `main` (`43f1d4a9e`) and the `scala-reflect` fix.

## Why the first analysis missed scala-reflect

The first version of this file listed `parboiled2, pekko, slick -> scala-reflect` as "macro implementation classes
(compile time only)". That was wrong, and the server shipped without a jar it needs: it shut down with
`NoClassDefFoundError: scala/reflect/api/Trees$TreeApi` the first time it listed a pipeline's Outputs
(`scala-reflect-repro-red.txt`; CI e2e leg 3 found it).

- **The judgement.** `jdeps` reported the references. I grouped them by package name, saw macro code, and concluded nothing
  runs it, without reading the byte code or loading the classes. The JVM does not need the code to run: when it loads a
  class its verifier checks the whole class, and `slick.lifted.ShapedValue`, which every query with `getOrElse` loads,
  holds macro methods whose types are in `scala-reflect`.
- **The suite could not see it.** A test dependency also brings `scala-reflect`, so every spec ran with it.
- **The runs did not reach it.** The packaged-jar runs never listed Outputs.

## Totals

- 252 shipped before, 137 after.
- **Added: none. Changed version: none.**
- Removed: 115, all reached only through `spark-core` / `spark-sql` in the base's compile dependency tree
  (`raw/libraries-removed.txt`). 12 of them are `org.apache.spark` itself.
- Kept, now declared directly because only Spark brought them: `hadoop-client-api` 3.3.4, `hadoop-client-runtime` 3.3.4,
  `at.yawk.lz4:lz4-java` 1.11.4, `jul-to-slf4j` 2.0.7, `org.scala-lang:scala-reflect` 2.13.15.
- Held: `zstd-jni` 1.5.5-4 (parquet-hadoop alone resolves 1.5.0-1; `build-red.txt` E).

## Every reference from a kept library to a missing one

`jdeps` on the jar, filtered to classes the base jar had and this one lacks, gave 3,981 references before `scala-reflect`
was declared (`raw/linkage.txt`). All of them, by surviving and missing library, none left out:

| Surviving -> missing | Refs | Can server code reach it? How known, and what would happen |
| --- | --- | --- |
| parboiled -> scala-reflect | 3452 | **Yes, fixed.** Verification of its classes loads the types; `ServerClasspathLinkageSpec` red without the jar |
| slick -> scala-reflect | 232 | **Yes, the crash.** `AnyOptionExtensionMethods.getOrElse` -> `ShapedValue`; fixed |
| pekko-parsing -> scala-reflect | 167 | **Yes by the same mechanism, fixed** |
| hadoop-client-api -> log4j 1.2 | 46 | No. Daemon classes (`HttpRequestLog`, `LogLevel`, `TaskLog`, YARN appenders, `EventCounter`, `Log4Json`): no static reference chain from `com.helio`, callers are Hadoop's own web server and tasks. `StringUtils` is on the Parquet path: it links, and its log4j use is a shutdown hook registered by `startupShutdownMessage`, which nothing outside `StringUtils` calls. Would be `NoClassDefFoundError` in a Hadoop daemon |
| commons-logging -> log4j-api, log4j 1.2, servlet | 12, 3, 2 | No. Adapters loaded by name by `LogFactory`, which picks SLF4J (probe); the servlet cleaner only in a servlet container |
| HikariCP -> metrics-core | 14 | No. `HikariPool.setMetricRegistry(null)` runs at boot; every instruction naming codahale is behind its `ifnull` test (byte code). Only `HikariDataSource` and `HikariPool` call the setters; Slick sets no registry |
| HikariCP -> javassist | 11 | No. `JavassistProxyFactory` is Hikari's build-time generator; nothing references it |
| grpc-netty-shaded -> log4j-api, log4j 1.2 | 8, 4 | Referenced, not taken: `InternalLoggerFactory` (reachable from the Google storage client) tries SLF4J first and takes log4j only when SLF4J is a no-op. The server has Logback |
| grpc-netty-shaded -> compress-lzf | 8 | No. LZF handlers nothing references |
| grpc-netty-shaded -> jetbrains annotations | 6 | Annotations; the JVM ignores a missing annotation class |
| hadoop-client-runtime -> javax.inject, jersey | 7, 2 | No. Shaded Jersey CDI support and paranamer; no static reference chain from `com.helio` |
| logback-core -> xz | 3 | No. Only for a rolled file named `*.xz`, asked by name first, falling back to GZ; `logback.xml` rolls no file |
| flyway-core -> log4j-api | 3 | No. `LogFactory` picks SLF4J before it looks for log4j2 (byte code) |
| flyway-core -> commons-text | 1 | No. `ConfigUtils.getPossibleFlywayConfigurations` has no caller in the jar; an unknown key still gives Flyway's own error (`raw/flyway-unknown.txt`) |

Our own classes: **no** reference from `com.helio` to anything missing.

**Loading, not just references.** Every class of the final jar was loaded and verified, none run, and the failures compared
with the base jar: 24 classes fail that did not before, all in the rows above (logback XZ, Hikari codahale and javassist,
netty LZF and log4j adapters, commons-logging adapters, Hadoop log4j appenders, Flyway's log4j2 logger). Without
`scala-reflect` there were 123, including `slick.lifted.ShapedValue` (`raw/linkage.txt`).

**Loaded by name.** Every string constant, service file and config resource of the jar was searched for names of missing
classes. Besides the rows above: Jackson's and Parquet's shaded Jackson's deny list of `commons-collections` gadget classes
(string comparison); `ScalaRunTime` comparing superclass names with `scala.xml`; gRPC comparing class names with netty's
`DomainSocketAddress`; Cloud SQL's GraalVM native-image feature; logback's `CallerData` package name. None loads a class.

## Test classpath against the server's

`raw/test-only-libraries.txt` lists all 36 libraries on the test classpath and not in the jar. **No library is on both
at two versions.**

| Test-only | Who needs it at run time |
| --- | --- |
| scalatest (15 artifacts), scalactic, mockito-core, byte-buddy, byte-buddy-agent, objenesis, pekko-testkit, pekko-http-testkit, json-schema-validator, itu, snakeyaml, embedded-postgres (and 4 binaries), commons-compress, commons-io, commons-lang3 | nobody: no server class, service file or config names any of their classes |
| xz | nobody: logback's XZ rolling, above |
| jackson-dataformat-yaml | nobody: two logstash decorators for a YAML log format that `logback.xml` does not configure |
| scala-xml | nobody: a class-name comparison in `ScalaRunTime`, and the reflection compiler's `getModuleIfDefined`, which answers no-symbol when it is absent |

## The guard

`ServerClasspathLinkageSpec` (two cases, about 10 s, runs with the backend suite):

1. reads every class and configuration file the server ships and fails on a mention of a class only the test classpath
   has. Six reviewed cases, each with its reason; a new one fails, and so does a reviewed line nothing mentions any more;
2. loads and verifies every class of the backend, Slick, Pekko, parboiled, spray-json and scala-bcrypt on the server's
   classpath alone.

Both are red without `scala-reflect` (`linkage-red.txt`). It cannot see a class name built at run time, or a library that
neither classpath has and that only a method call reaches.

## Jar differences that are not a library change

- Service files (`raw/services-diff.txt`): those that left belong to Spark, Jersey/HK2, Jetty, log4j, ORC and
  `jcl-over-slf4j` (the Commons Logging factory, see the probe), plus `javax.annotation.processing.Processor` (compile
  time) and `java.time.chrono.Chronology` (threeten-extra's extra calendars; main never asks for a chronology).
- `...databind.Module` no longer lists `DefaultScalaModule` (jackson-module-scala was Spark's). The log encoder loads
  modules from that file. No log call passes structured arguments, and both `ObjectMapper`s in main are tree-model only.
- `...BlockHoundIntegration` no longer lists netty's entry (netty was Spark's); grpc's shaded one stays. A test-tool hook.
- `javax/annotation/Resource$AuthenticationType.class` comes from `javax.annotation-api` 1.3.2 instead of
  `jakarta.annotation-api` 1.3.5 (two jars carried it; assembly takes the first). Same enum.
- `application.conf` differs by the removed `spark {}` block only.

## The 33 pins

| # | Pin | Now | Why |
| --- | --- | --- | --- |
| 1 | jackson-core 2.18.11 | stays | logstash encoder, Google libraries, Flyway |
| 2 | jackson-databind 2.18.11 | stays | same |
| 3 | jackson-annotations 2.18.11 | stays | same |
| 4 | jackson-datatype-jsr310 2.18.11 | stays | Flyway brings 2.15.2 |
| 5 | jackson-dataformat-toml 2.18.11 | stays | Flyway |
| 6 | jackson-module-scala 2.18.11 | goes | only Spark's tree |
| 7-18 | netty x 12 (codec, codec-http, codec-http2, common, handler, handler-proxy, transport, transport-native-epoll, transport-native-kqueue, transport-native-unix-common, buffer, resolver) | go | only Spark's tree (Google libraries use grpc's shaded netty) |
| 19 | grpc-netty-shaded 1.75.0 | stays | Google Cloud Storage |
| 20 | protobuf-java 3.25.5 | stays | Google libraries |
| 21 | ivy 2.5.2 | goes | only Spark's tree |
| 22 | commons-lang3 3.18.0 | goes | only Spark's tree |
| 23-25 | log4j-api, log4j-core, log4j-1.2-api 2.25.5 | go | only Spark's tree |
| 26 | org.lz4:lz4-java 1.8.1 | goes | a relocation POM nothing asks for now |
| 27 | at.yawk.lz4:lz4-java 1.11.4 | becomes a direct dependency | Hadoop's codec for Parquet `LZ4`; the advisory reason moved with it |
| 28 | aircompressor 2.0.3 | stays | Parquet `LZ4_RAW`; parquet-hadoop asks for 0.21 (`build-red.txt` B) |
| 29 | zookeeper 3.8.6 | goes | only Spark's tree |
| 30 | zookeeper-jute 3.8.6 | goes | only Spark's tree |
| 31 | commons-compress 1.26.2 | goes | only Spark's tree on the compile classpath |
| 32 | guava 33.7.2-android | stays | declared directly; Google libraries |
| 33 | snappy-java 1.1.10.13 | stays | Parquet |

Stay: 10 pins (1-5, 19, 20, 28, 32, 33). Go: 22, plus `at.yawk.lz4` which changes from a pin to a dependency. One new
hold: `zstd-jni`. `dependencyOverrides` now has 11 lines.

## Advisory scan

`raw/osv.txt`: osv-scanner 2.5.1 (the version CI pins) with `backend/osv-scanner.toml`, which suppresses nothing:
0 findings over 252 packages before and over 137 after.
