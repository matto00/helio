## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 77fcc33c9438e44307145d7e2418ef3877011465 (code b33dbbdbf, evidence 77fcc33c9). Base 187364658, resolved live.

### Phase 1: Spec Review — PASS

Issues: none that block.

- **Nothing refers to Spark.** I ran both D7 commands. They print only what D7 allows, plus the live specs the deltas rewrite at archive. I also searched `frontend/`: only sparklines and the Sparkles icon.
- **Settings list.** `SPARK_MASTER_URL` is gone from the skill, `.env.example` and `application.conf`. No `SPARK_*` name is left in tracked files.
- **Left alone.** No migration changed. `PipelineExecutionBackend.scala` and `PipelineRunCache.scala` change in comments only. `ApiRoutes` loses one argument and one import; `Main` swaps the Spark start for `JulBridge.install()`.
- **Deltas.** `openspec validate --strict` passes; removed and modified requirements match their live headings.
- **C1 to C5** are honoured.

### Phase 2: Code Review — PASS

**Gates.** The change touches `backend/**`, not `frontend/**`.
- Full backend suite: reused, not re-run. Six recorded shards on b33dbbdbf, all with one code key (fee7b086) and exit 0. The totals I read in the logs add up to 16,691 passed, 0 failed, 27 canceled, 1,564 suites, as `proof.md` says.
- Run by me, all pass: check:test-rules, spec-structure, openspec, dependabot and its self-test, cloud-run-cpu, scala-quality, helio-mcp-types, schemas, repo-integrity, precommit-ci-parity; Prettier and ESLint on the changed files.
- osv-scanner with the repository config over the after-SBOM: no issues, 136 packages.

**Spot check (deliberate fault).** I dropped `lz4-java` for one sbt session with `set`, changing no file, and ran three specs: 21 passed, 2 failed. The `lz4` case of `ParquetRowsSpec` fails with "not a valid Parquet file", and so does the lz4-java floor in `TransitiveJarLinkageSpec`. The recorded raw runs show the aircompressor floor, `JulBridgeSpec` (missing and doubled) and the D6 survivors red too.

**Libraries.** I compared the two SBOMs myself: 252 before, 136 after, none added, no version changed, 116 removed. Both raw lists match.

**Loaded by name.** `jdeps` cannot see this, so I read every string constant in the after jar and looked for names of classes and files that only the base jar has.
- All 17 hits are optional probes, class-name comparisons or compile-time code: Hikari metrics, logging adapters, logback XZ, Jackson's block list, grpc's channelz and binlog address checks, Cloud SQL's native-image feature, parboiled macros, `scala.xml` in ScalaRunTime.
- Between the jars, outside our own classes, only four common entries differ: two service files, `application.conf`, and `Resource$AuthenticationType`. The evidence explains the last two and the Jackson service file. The fourth, `BlockHoundIntegration`, is listed in the raw diff only; it is a test-tool hook.

**Pins.** 11 overrides remain and each artifact is in the after-SBOM. The comments I checked are true, including the one on the test flags (25 cases need `java.util`; `java.lang` is kept beside it, as the ticket asks).

**Reworded comments.** Checked against callers: the `*Internal` repository methods are still used by the run path for a non-owner run, `readDatasetRows` has two callers, and the join-naming comment holds.

**Removed tests.** The titles match the deleted files. The one title not listed (the lz4-java floor from `Lz4CodecSpec`) survives under the same name in `TransitiveJarLinkageSpec`.

**Test rules.** Two fixture cases added to an existing loop, one floor moved, one new unit spec. No browser test.

### Phase 3: UI Review — PASS (start-up only, no UI change)

- After jar, no `--add-opens`, lane database, port 10648: healthy. The source client gives the same results as the executor's run once ids and times are blanked. No class-loading error in any server log. Every log line after Logback starts is JSON.
- After image, booted as built: healthy after about 4 s; `/api/dashboards` without a session gives 401.
- Parquet inside the after image: none, snappy, zstd, LZ4 and LZ4_RAW read 3 rows; brotli is refused with the usual message.
- The claim that the base jar dies without the flags is true: its log shows the `StorageUtils$` access error shutting the JVM down.

Everything I started is stopped. No file outside this report changed in the worktree.

### Overall: PASS

### Non-blocking Suggestions

- The ticket says "check both" of HEL-841 and HEL-1460. The change folder records no result. The driver should settle them, or the PR should say what was found.
- The code commit says "drop the 23 pins nothing needs". 22 go; `at.yawk.lz4` becomes a direct dependency, as `libraries.md` says. Use the right count in the PR.
- `changed-files.md` has some wrong stock descriptions, for example `hel578/README.md` as "one constructor argument less".
- `libraries.md` could name the `BlockHoundIntegration` difference beside the other merged-jar differences.
- CI's image job reads only snappy and zstd. Reading `types_lz4` there too would cover the library most easily lost. Not required: `ParquetRowsSpec` catches it.
