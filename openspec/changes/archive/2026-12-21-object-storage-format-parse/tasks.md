## Standing Constraints

- [C1] RETIRED, superseded by C3 (was: encoding allow-list and RLE run-header pre-scan).
- [C2] RETIRED, superseded by C3 (was: thrift walk, chunk ranges, page rebuild in-process). Its surviving terms are in C3.
- [C3] Owner ruling (escalation HEL-578-1797635050636-e3afec): Parquet is decoded in a short-lived child JVM with its own -Xmx/-Xss; OOM, StackOverflow, crash or timeout gives a curated fetch error and never touches the parent; wall-clock timeout + kill; output byte and row caps, parent parses output with the bounded JSON scan; one child at a time; explicit minimal env, no inherited secret (proved by key name, values never printed). Survives from C1/C2: hostile-fixture test + mutation per bound, every file under 400 lines, 3 executor cycles (the earlier +2 does not carry over); a round-6 design REFUTE or executor budget exhaustion escalates to the owner. Any prod memory change is made in cd-backend.yml in this PR and called out in the PR body; never touch prod.
- [C4] Owner ruling 2026-12-20: production `--memory` 2Gi -> 3Gi with `MaxRAMPercentage` 75 -> 50 is approved for this PR. Both deploy paths, the Dockerfile, `check-cloud-run-cpu.mjs`, `docs/deployment.md` and the affected living specs stay in step; the unchanged 1,536 MB heap and the child start-up time are proved on this branch's own image; the PR body calls it out as a deploy change with a cost; it ships with the next release and nobody touches prod.

## 1. Tests: red first (driver C12 orders these before implementation)

- [x] 1.1 Write `CsvRowParserCharacterizationSpec` pinning engine CSV rows (blank/quoted-empty/whitespace -> null, padding, blank lines, quotes, CRLF, untrimmed) via the existing engine entry point; red under a named loader mutation, revert, green on unmoved code; commit the raw red run as `.txt` under the change dir `evidence/`
- [x] 1.2 Commit `backend/src/test/resources/hel578/` generator, `requirements.txt`, `README.md` and every D10 fixture; verify the command reproduces them (byte for byte, or by content where the writer is not deterministic, saying which)
- [x] 1.3 Write `ObjectFormatSpec`, `ObjectFormatParserSpec`, `ParquetChildProcessSpec` and the hostile-file spec per D7-D10 (split under 400 lines each; hostile tests assert the exit code as well as the message; the crash test also proves the child ran, since a failed start exits 1 too); commit the raw red run as `.txt` before implementation

### Backend

## 2. Shared seams (behaviour-preserving)

- [x] 2.1 Move `loadCsvRowsFromBytes`/`parseCsvLine` verbatim to public `domain/engine/CsvRowParser`; `EngineFileParseOps` delegates; 1.1 and existing CSV specs stay green
- [x] 2.2 Extract `SchemaInferenceEngine.jsonRows`; `fromJson` uses it; existing `SchemaInferenceEngine*Spec`s stay green
- [x] 2.3 Widen `JsonValueScan` to `private[helio]` (visibility only); existing specs stay green
- [x] 2.4 Declare `parquet-hadoop` 1.13.1 in `build.sbt` with a track-Spark comment; `generateSbom` components identical before/after (saved diff)

## 3. Parse layer (`services/sources/formats/`)

- [x] 3.1 `ObjectFormat` + `resolve` (D2) and `ObjectFormatLimits` (D7; the Parquet message also names decoded size); ObjectFormatSpec green
- [x] 3.2 CSV, JSON (`JsonDocumentRows`) and NDJSON (`NdjsonRows`) branches (D3-D5a); their specs green
- [x] 3.3 `ParquetChildMain` + `ParquetRowJson`: footer checks (a)-(c), value mapping, output, exit codes, self-halt (D6)
- [x] 3.4 `ParquetChildProcess`: launch, limits, class path input, crash-file flags (also `-XX:-DumpReplayDataOnError`), empty env, stdin writer, bounded output, timeout and kill, temp dir, one-slot semaphore (D6); no process or temp dir left after any outcome
- [x] 3.5 `ParquetRows` (magic and footer-length check, exit code to message, D5a count, caps) `ObjectFormatParser.parse` and the `ParquetReadCheck` main (D6); all parser specs green

## 4. Deploy, CI and docs (D6a, D11)

- [x] 4.1 "Parsing object bytes" paragraph in `domain/connectors/README.md`: the layer, the D11 contract (the permit can add 30 s to `parse`'s 15 s), Parquet child
- [x] 4.2 `--memory=3Gi` in `cd-backend.yml` and `infra/deploy-backend.sh`; `Dockerfile` 50.0/33.3; `check-cloud-run-cpu.mjs` + self-test (3Gi, and memory x percentage = 1,536 MiB); `ContainerJvmFlagsSpec`; `docs/deployment.md`; the stale 2 GiB/75% statements in `helio-env-vars/SKILL.md`, `RunLimits`, `SourceReadLimits`, `DraftPreviewConfig`, `DraftPreviewHeapSpec`
- [x] 4.3 `docker-image` CI job: run `ParquetReadCheck` in the built image on the snappy and zstd fixtures, asserting the row count, bounded (`docker run --rm -i --entrypoint java`), job timeout arithmetic updated (only 89 s of headroom today). The step is written and its exact command was run against this branch's image locally (evidence/5.2); it has not yet run in GitHub CI.

## 5. Tests: integration and regression

- [x] 5.1 `ObjectFormatEnvelopeSpec` per D9
- [x] 5.2 Build the image from this branch; in it, `-m 3g --cpus 1`: record MaxHeapSize, child wall time and peak memory for honest and hostile fixtures, and reads through `ParquetReadCheck` with every default (the only proof of that default, and of the launch path on musl); compare with D6a
- [x] 5.3 Run the touched specs plus CSV/upload/SchemaInference/JsonValueScan/REST-issuer specs in shards (`nice -n 19 sbt -J-Xmx3g`), evidence runs saved whole
- [x] 5.4 Mutations, each turning its named test red, recorded: explicit-over-extension, byte cap, JSON value count, NDJSON early stop, and for the child: heap flag, `MaxDirectMemorySize`, caught-OOM exit code, crash-file flags, stack-error exit, interrupt, timeout, output cap, exit-code check, env clear, semaphore, temp-dir delete, stdin writer thread, each footer check; and the memory x percentage check

## 6. Shared CSV loader bound (driver change request, 2026-12-20)

- [x] 6.1 Red first: specs asserting the stored cell count for a one-column header + millions-of-commas line (run loader and upload inference), quotes past the cut-off, and refusal of a header wider than the cell cap with no rows (upload, run and parse layer); raw red run committed as `.txt`
- [x] 6.2 `CsvRowParser` and `SchemaInferenceEngine.parseRfc4180Row` stop storing data cells past the header width; `CsvLimits` refuses an over-wide header; preview checked and bounded without changing visible output; characterization and existing CSV specs green; a mutation per bound
