# Libraries, before and after

Before = SBOM of the base `187364658`, after = SBOM of `b33dbbdbf` (`sbt generateSbom`, compile classpath). After the
merge of `main` (`43f1d4a9e`, HEL-609 and HEL-2275) the SBOM of `b596d5c6a` is the same 136 lines.

## Totals

- 252 shipped before, 136 after.
- **Added: none. Changed version: none.** (`comm` of the two `group:name version` lists.)
- Removed: 116. All 116 are reached only through `spark-core` / `spark-sql` in the base's compile dependency tree
  (`raw/libraries-removed.txt`: 96 through both, 20 through `spark-sql` alone). None was reachable from another declared
  dependency. 12 of them are `org.apache.spark` itself.
- Kept, now declared directly because only Spark brought them: `hadoop-client-api` 3.3.4, `hadoop-client-runtime` 3.3.4,
  `at.yawk.lz4:lz4-java` 1.11.4, `jul-to-slf4j` 2.0.7.
- Held: `zstd-jni` 1.5.5-4 (parquet-hadoop alone resolves 1.5.0-1; `build-red.txt` E).

## Removed libraries that something else refers to

The tree shows who *declares* a library. To find code that *refers* to one without declaring it, `jdeps -verbose:class`
was run over the after jar and filtered to classes the base jar had and the after jar lacks
(`raw/jdeps-lost-references.txt`). Every remaining reference is an optional or compile-time path:

| From | To (now absent) | Why it does not matter |
| --- | --- | --- |
| parboiled2, pekko, slick | `scala-reflect` | macro implementation classes (compile time only) |
| flyway-core `ConfigUtils` | `commons-text` `FuzzyScore` | "did you mean" suggestions for unknown configuration keys; an unknown key still gives Flyway's own `Unknown configuration property` error on the after jar (`raw/flyway-unknown.txt`) |
| flyway-core, commons-logging, grpc's shaded netty | `log4j` / `log4j2` | alternative logging adapters; SLF4J is chosen (probe) |
| hadoop-client-api | `log4j` 1.x | daemon log appenders and helpers (`HttpRequestLog`, `TaskLog`, `StringUtils`' daemon start-up message); every Parquet codec reads without it (`raw/parquet-samples.md`, after image) |
| hadoop-client-api | `javax.inject`, `jersey.repackaged` | Jersey CDI support, server side |
| HikariCP | `codahale.metrics`, `javassist` | metrics are not configured; javassist is Hikari's build-time proxy generator |
| grpc's shaded netty | `compress-lzf`, `jetbrains annotations` | optional codec; annotations |
| logback | `tukaani.xz` | XZ compression of rolled files; the backend logs to the console only |
| commons-logging | `javax.servlet` | servlet-container cleanup listener |

`jdeps` cannot see a class loaded by name. That is covered by the service-file comparison below, the probe, and the runs
in `proof.md`.

Service files (`raw/services-diff.txt`): those that left belong to Spark, Jersey/HK2, Jetty, log4j, ORC and
`jcl-over-slf4j` (the Commons Logging factory, see the probe), plus `javax.annotation.processing.Processor` (compile
time), and `java.time.chrono.Chronology` (threeten-extra's extra calendars; main never asks for a chronology).

Three differences in the assembled jar that are not a library change:

- `META-INF/services/com.fasterxml.jackson.databind.Module` no longer lists `DefaultScalaModule` (jackson-module-scala was
  Spark's). The log encoder loads modules from that file. No log call passes structured arguments, and both
  `ObjectMapper`s in main are tree-model only.
- `META-INF/services/reactor.blockhound.integration.BlockHoundIntegration` no longer lists
  `io.netty.util.internal.Hidden$NettyBlockHoundIntegration` (netty was Spark's); grpc's shaded netty entry stays. It is
  a hook for the BlockHound test tool, which the backend does not use.
- `javax/annotation/Resource$AuthenticationType.class` now comes from `javax.annotation-api` 1.3.2 instead of
  `jakarta.annotation-api` 1.3.5 (two jars carried the same class; assembly takes the first). Same enum.

`application.conf` in the jar differs by the removed `spark {}` block only.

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
0 findings over 252 packages before and over 136 after.
