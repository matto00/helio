## Context

See proposal.md for why. Tree facts (verified, `.concertino/runs/HEL-578/evidence/premise-validation.md`):
- Run-path CSV rows: `EngineFileParseOps.loadCsvRowsFromBytes` (engine-private; line-based split, blank cell -> null,
  short rows padded, blank lines skipped, HEL-1408). `DataSourceCsvSupport` (`services/sources/`): UTF-8 helpers only.
  `CsvLimits` (`services/sources/`): 15 MiB, 50k rows, 300k cells, `scan`, `violation`.
- `SchemaInferenceEngine.fromJson` selects rows inline; `inferSchemaFromRows` is the HEL-473 rows-to-schema facade.
- HEL-468 envelope = `CreateSourceEnvelope`: `inferSchema`'s `Left(err)` becomes `fetchError` unmodified (HTTP 2xx).
- HEL-449's SPI is `ConnectorDriver`. HEL-2181 `ConnectorTransport.File`: uploads/URL fetches, no driver.
- `parquet-hadoop` 1.13.1 + `hadoop-client-*` 3.3.4 already ship via Spark 3.5.9. Four design rounds showed it sizes
  allocations and recursion from file-supplied numbers in many places, and prod's JVM runs
  `-XX:+ExitOnOutOfMemoryError`, so one hostile file decoded in-process would take the whole instance down.

## Goals / Non-Goals

**Goals:** one synchronous parse function for the GCS/S3 drivers' `inferSchema`/`fetch`; curated `Left`s only; bounded
memory; the CSV run path unchanged. **Non-Goals:** an object-storage transport or registry kind (HEL-564/568),
streaming (HEL-1257), compressed objects, wiring into any route (no caller exists yet), a pool of warm children.

## Decisions

**D1. Location: `services/sources/formats/`**, next to the `file` transport's parsers and `CsvLimits`; that transport
has no bytes-to-rows seam beyond the engine's private CSV loader, so this becomes the seam. Files (each under 400
lines): `ObjectFormat`, `ObjectFormatParser`, `ObjectFormatLimits`, `JsonDocumentRows`, `NdjsonRows`, `ParquetRows`,
`ParquetChildProcess`, `ParquetChildMain` (child entry), `ParquetRowJson` (values), `ParquetReadCheck` (D6).

**D2. API.** `ObjectFormat` sealed: `Csv | Json | Ndjson | Parquet`. `ObjectFormat.resolve(explicit: Option[String],
objectKey: String): Either[String, ObjectFormat]`: explicit wins (trimmed, case-insensitive, blank = absent); unknown
explicit is `Left`, never an extension fallback; else the key's last extension (`.csv`, `.json`, `.ndjson`, `.jsonl`,
`.parquet`, case-insensitive); else `Left` asking for a format. `ObjectFormatParser.parse(bytes, format, caps =
Caps.Default): Either[String, Vector[JsValue]]`, plus `parse(bytes, explicit, objectKey, caps)`.

**D3. CSV reuses the run-path loader.** Move `loadCsvRowsFromBytes`/`parseCsvLine` verbatim into public
`domain/engine/CsvRowParser`; `EngineFileParseOps` delegates. Values map to `JsString`/`JsNull`. A characterization
spec pins the engine's CSV rows first (red under a loader mutation, green on unmoved code, green after the move).
Malformed here only: invalid UTF-8 (`DataSourceCsvSupport.isValidUtf8`), empty/blank header, an unbalanced quote on any
line (the line-based loader would mis-split it; the run path keeps its leniency). Rejected:
`SchemaInferenceEngine.parseCsvRows` (trims cells, 10 preview rows: not what the run path reads). After the move,
cells past the header are no longer stored (they were always dropped; `scan` only counts line 1) and a header wider
than `maxCells` is refused even with no rows (driver change request, tasks 6.x).

**D4. JSON reuses fromJson's selection.** Extract `SchemaInferenceEngine.jsonRows(json): Vector[JsObject]`; `fromJson`
calls it (behaviour-preserving). Top level neither array nor object is `Left`; an array with no objects is zero rows.
`RestRootSelector.rows` is not used: it takes a JSON pointer and keeps non-object elements, which inference drops.

**D5. NDJSON.** UTF-8, lines (LF/CRLF), blank lines skipped, each parsed with spray; a parse failure or non-object line
is `Left` with the 1-based line number; row `maxRows + 1` stops with the limits `Left`.

**D5a. JSON value budget, before parsing.** Spray costs ~82 B per value (`estimateParseBytes`): a 15 MiB
`[{"a":[0,0,...]}]` is ~7.5M values (~600 MB) in one row. Widen `JsonValueScan` to `private[helio]` (visibility only);
`JsonValueScan.count(ByteString.fromArrayUnsafe(bytes), caps.maxJsonValues)` over 750,000 (`MaxJsonValues`) is the
limits `Left`. Worst case 82 x 1.5M + 17/4 x 15 MiB = 189,846,720 B < `DefaultReadBudgetBytes` 402,653,184 B. Spray
itself refuses nesting deeper than 1,000.

**D6. Parquet is decoded in a short-lived child JVM** (owner ruling, escalation HEL-578-1797635050636-e3afec, C3), with
the `parquet-hadoop` 1.13.1 Spark already brings, declared explicitly in `build.sbt` (same version; `generateSbom`
components identical, saved diff). Every allocation or recursion class is bounded by the child's own limits, not by a
list of guards. Measurements: `.concertino/runs/HEL-578/evidence/child-jvm-probe.md`.
- **Launch.** `ProcessBuilder(java.home + "/bin/java", flags, "-cp", classPath, ParquetChildMain, caps as numbers)`, cwd
  inherited (prod's class path is the relative `helio-backend.jar`). `classPath` is a launcher input whose default is
  `java.class.path`: right in prod and `sbt run`, wrong in forked tests, where it holds only sbt's three worker jars, so
  specs pass their `URLClassLoader`'s URLs. Tests therefore do not prove the default; 4.3 and 5.2 do, in the built image,
  through `ParquetReadCheck`: a ~15-line main shipped in the jar (the JRE image cannot compile one) that parses stdin with
  every default and prints only the row count or the curated message. The prod image (`eclipse-temurin:21-jre-alpine`) has
  `/opt/java/openjdk/bin/java` and `jspawnhelper`. A missing binary or failed start is a curated `Left`.
- **Limits.** `-Xmx256m -Xss1m -XX:MaxDirectMemorySize=64m -XX:MaxMetaspaceSize=96m -XX:ReservedCodeCacheSize=32m
  -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:-UsePerfData -XX:+ExitOnOutOfMemoryError`. The main thread's stack is
  set by decoding on a `Thread` with an explicit 1 MiB stack, whose handler maps every `Throwable` to an exit code.
- **Crash files.** `-XX:ErrorFile=<temp dir>/hs_err.log -XX:-CreateCoredumpOnCrash`: without them a native crash (snappy
  and zstd are native) leaves `hs_err_pid*.log`, and possibly a core, in the server's own directory (measured).
- **Environment.** `environment().clear()`, nothing added, so the child inherits no variable. Proven by key name: a
  test-only main prints its key names; the set minus `LD_LIBRARY_PATH` (set by the musl java launcher itself) must be
  empty, while the parent's is not (positive control).
- **Network.** The child opens no socket; `-Djdk.net.hosts.file=/dev/null` makes every JVM name lookup fail. This is not
  an OS sandbox: Cloud Run gives us no namespace to drop. Residual, stated: isolation is against resource exhaustion and
  crashes, not against code execution in the child, which could read the parent's environment through `/proc`.
- **Input.** Object bytes on stdin from a writer thread (so a full pipe cannot deadlock the reader); a broken pipe is
  ignored, the exit code decides. `-Djava.io.tmpdir` is a fresh dir, deleted in `finally` (zstd and snappy unpack a
  native library there, and Cloud Run's disk is memory).
- **Output.** One JSON array of row objects on stdout; `System.out` is captured then redirected to stderr, stderr is
  discarded, JVM text is kept off stdout (`-XX:+DisplayVMOutputToStderr -Xlog:disable`), logback is off
  (`-Dlogback.configurationFile` to a child-only no-op file). The parent buffers at most `maxChildOutputBytes` (40 MiB)
  then kills the child: limits `Left`. Output counts only if the exit code is 0, then goes through the D5a count, spray,
  and the row and cell caps, exactly as untrusted JSON.
- **Exit codes.** 0 rows; 10 a cap; 3 out of memory -> both the limits message; 12 unsupported codec or encryption ->
  "uses a Parquet feature that is not supported"; 11 any other `Throwable`, `StackOverflowError` included -> "not a
  valid Parquet file"; anything else (killed, crashed) -> "could not be read". 3 comes from the JVM flag for heap and
  from the child's own handler for any `OutOfMemoryError` it catches, also as a cause: the JDK throws the direct-memory
  one itself and the flag does not see it (measured on a valid snappy file with one 70 MiB string).
- **Time.** 10 s wall clock, then `destroyForcibly` and a short wait: "took too long to read". Under Pekko's 20 s
  request timeout and ~15x the slowest measured honest read (0.65 s, 300,000 cells, 1 CPU). The child also halts itself
  after 15 s, so it cannot outlive a dead parent. Stdout is drained on its own
  thread, so the timeout or an interrupt of the waiting caller kills the child at once.
- **Concurrency.** One child an instance: callers take the single large-read permit (D11), and `ParquetChildProcess` has
  its own fair one-slot `Semaphore`, waited for at most 5 s then a curated "busy" `Left`, so a caller that forgets the
  permit cannot start two. It does not take `LargeReadGate` itself: one permit, held by the caller, would deadlock.
- **Which guards stay.** Parent: the byte cap, and (j) reduced to `PAR1` at both ends and a footer length inside the
  input, because they are free, and save a start on non-Parquet bytes. Child: (a) rows, (b) rows x columns and
  (c) leaf values from the footer, because they give an honest over-size file a quick exact answer; they are not the
  defence. Dropped, since the child's heap, stack and clock bound what they bounded one by one: (d) uncompressed size,
  (e) codec factory, (f) dictionary, (g1) encoding allow-list (delta and byte-stream-split files now read), (g2) run
  pre-scan, (h) decode budget (now the output cap), (i) thrift walk, (k) chunk ranges, (l) page headers, (m) rebuild.
- **Values** (from `GroupRecordConverter`, one record at a time): BINARY with STRING/ENUM/JSON -> string, other
  BINARY/FIXED -> base64; INT32/INT64 -> number (DATE -> ISO date; INT96 and UTC TIMESTAMP -> ISO-8601 `Z`; local
  TIMESTAMP -> ISO-8601, no zone); FLOAT/DOUBLE -> number (NaN/Infinity -> string); BOOLEAN; DECIMAL -> exact number;
  LIST -> array; MAP -> object with string keys; other groups -> object; missing optional -> null.

**D6a. Prod memory rises to 3 GiB; the parent heap does not change.** Child ceiling: heap 256 + direct 64 + metaspace 96
+ code 32 + zstd window 128 (its default maximum) + 64 stacks, GC and libraries = 640 MiB (measured: 158 MiB honest,
292 MiB hostile). At 2 GiB, 2,048 - 1,536 heap = 512 MiB must already hold all of the parent's non-heap, so a child does
not fit and the kernel would kill the container. At 3 GiB: 3,072 - 1,536 - 640 = 896 MiB for the parent's non-heap, more
than today. So `--memory=3Gi` in `cd-backend.yml` AND `infra/deploy-backend.sh`, and the `Dockerfile` goes to
`MaxRAMPercentage=50.0`, `InitialRAMPercentage=33.3`: measured the same 1,536 MiB and 1,024 MiB, so every budget in
`SourceReadLimits`, `RunLimits` and `DraftPreviewConfig` stands. Also `check-cloud-run-cpu.mjs` and its self-test, which
gains a parity check of memory x percentage = 1,536 MiB so neither can move alone; `ContainerJvmFlagsSpec`;
`docs/deployment.md`; stale 2 GiB comments. Owner-visible deploy change (larger billed instance), called out in the PR.

**D7. One caps value, one message.** `ObjectFormatLimits.Caps(maxBytes, maxRows, maxCells, maxJsonValues,
maxChildOutputBytes)`; `Caps.Default` = `CsvLimits` byte/row/cell caps, `MaxJsonValues`, 40 MiB; only it reads globals.
Parent estimate for the largest child output: 82 x 1.5M + 17/4 x 41,943,040 + input 15,728,640 + one output copy
41,943,040 = 358,929,600 B < 402,653,184 B. Order: byte cap -> UTF-8 (text) -> CSV `CsvLimits.scan` (not `violation`) vs
`caps`; JSON/NDJSON D5a, then rows and rows x top-level keys; Parquet D6. Every breach returns exactly
`ObjectFormatLimits.message(format, caps)`; `CsvLimits.message` is untouched.

**D8. Curated messages.** Fixed templates; no `getMessage`, class names or input snippets. A test asserts no `Left` in
the suite contains `Exception`, `at com.`, `at org.` or `\n\tat`.

**D9. Envelope proof.** A stub `ConnectorDriver` through `CreateSourceEnvelope.build`: malformed, and a child that runs
out of memory, both give `fetchError = Some(<curated>)`, no schema, repository never called. Good objects assert
`inferSchemaFromRows(rows)` names, types and nullability.

**D10. Fixtures** in `backend/src/test/resources/hel578/` from a committed `gen_parquet_fixtures.py` (pyarrow==26.0.1 in
`requirements.txt`, exact command in `README.md`): types in none/snappy/gzip/zstd, v1 and v2 pages, a delta-encoded
column, a brotli file, a truncated copy, and hostile files that must each exhaust the CHILD: a few-KB 400 MiB string
(heap), a snappy 70 MiB string (direct memory), a forged footer list count (heap inside `open`), a deep schema (stack).
Timeout, crash, oversized output and a stdin that is never read use test-only child mains; the crash one is a real JVM
crash and asserts no new file in the cwd or temp dir. Every hostile test asserts its own cause (exit code and message),
never just a `Left`, or a child that failed to start would pass it. Each hostile test then proves the parent is alive by
parsing a good file. Mutations: D6's every bullet has one that turns a named test red. The `docker-image` CI job gains a
step running the child in the built image on the snappy and zstd fixtures: the native codecs depend on musl, which no
other test can see (an older snappy-java fails there and only there, measured).

**D11. Caller contract (README, task 4.1).** Refuse object over `caps.maxBytes` before reading it; read + parse inside
`LargeReadGate.withPermit` (a permit is taken only when `limit > systemDefault`: pass `caps.maxBytes`); once admitted
`parse` blocks up to 15 s on Parquet, so call it on a blocking dispatcher. Register `ObjectFormatLimits.message` with
`isLimitError` if needed. CSV here refuses unbalanced quotes; row objects do not keep column order.

## Risks / Trade-offs

- [Memory change ships with the next release] -> flag, percentages and their parity check land together in this PR.

## Gate-Chain Implications Checklist

Added at Delivery: the pre-commit hook runs `check:cloud-run-cpu` and its `:selftest`, and this change edits both scripts
(the memory constant, the new heap check, its test cases). `.husky/` itself is unchanged.

- **What does it execute?** Plain Node, no child process and no network. The check reads `cd-backend.yml`,
  `infra/deploy-backend.sh`, `infra/deploy-mcp.sh` and, new here, the `Dockerfile`, and matches text in them.
- **What environment does it inherit, and from where?** The hook's, git's `GIT_DIR` and `GIT_INDEX_FILE` included. Neither
  script runs git or reads an environment variable; the self-test only uses the system temp dir.
- **Does it write anything outside its own sandbox?** The check writes nothing. The self-test makes one `check-cpu-*` temp
  dir and removes it in a `finally`; this change does not touch that part.
- **Does it behave differently from a linked worktree than from a main checkout?** No: paths come from the script's own
  location. Both exited 0 in this linked worktree with `GIT_DIR` and `GIT_INDEX_FILE` set to its git dir, the repo stayed
  non-bare, and `test-gate-in-isolation.sh` passed for both.
- **What happens on its first run?** It passes, since the flag, the percentage and the check land in one PR. A branch cut
  before it keeps its own old script and files; a merge that takes only one side fails with the resulting heap named.
