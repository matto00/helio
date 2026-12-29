## Standing Constraints

- [C1] Never read, search or print a secrets file (.env, .env.<name>, scripts/concertino/.concertino.env, .claude/settings.local.json) and never dump an environment; stop on a refused call.
- [C2] No push, no PR, no CI run, until the driver gives the CI slot.
- [C3] Engine interface, `PipelineRunCache` and applied migrations: no code line changes (comments in the first two may); pipeline and Parquet behaviour does not change.
- [C4] Every shipped library that changes version or disappears and is not Spark's own is explained from the two SBOMs.
- [C5] One run per code version through gate-run.sh; at most 2 test workers, nice -n 19, one sbt at a time.

## 1. Before

- [ ] 1.1 In a detached worktree of the base: build the image, record its size, copy the jar out, write the SBOM
- [ ] 1.2 Write the probe class (D3) in scratch; run it on the base jar; its control must hold

## 2. Build

- [ ] 2.1 `build.sbt`: dependencies, pins, flags, comments (D1, D4)
- [ ] 2.2 After-SBOM; `evidence/libraries.md` with every difference and the 33 pins; osv scan as CI does it
- [ ] 2.3 Red runs: without `lz4-java` (the new `LZ4` case), without `hadoop-client-runtime`, without the `zstd-jni` hold, without the two test flags

## 3. Code

- [ ] 3.1 Red then green: `JulBridgeSpec`; `JulBridge`; call it from `Main` (D2)
- [ ] 3.2 Delete `SparkJobSubmitter`, its specs and helper; drop the argument from `ApiRoutes`, `Main` and the test files
- [ ] 3.3 `application.conf`, `.env.example`, `SparkUnsupportedKinds` rename, package README, comments
- [ ] 3.4 `LZ4` and `LZ4_RAW` fixtures in `ParquetRowsSpec` (green on the base build first); `TransitiveJarLinkageSpec` (D5, D6), red without each version floor; `removed-tests.json` (D6); `test-suite-weights.tsv`

## 4. Around it

- [ ] 4.1 `Dockerfile`, `isolatedBackend.ts`, `dependabot.yml`, the dependabot self-test's example
- [ ] 4.2 Docs, the settings list, schema description, helio-mcp comment; reword the Purpose line of `backend-dependency-security` by hand; delete `docs/spark-setup.md`, `infra/docker-compose.spark.yml` and the two dead spec directories
- [ ] 4.3 `docs/dependency-management.md`: all three Spark mentions, and the pointer to suppressions that no longer exist
- [ ] 4.4 The two D7 commands print only what D7 allows

## 5. Proof

- [ ] 5.1 Full backend suite once on the final code, in shards; hook checks; helio-mcp type check
- [ ] 5.2 After image from a clean detached worktree: size, healthy, Parquet read check, no `--add-opens`
- [ ] 5.3 Probe on the after jar; compare with 1.2
- [ ] 5.4 Packaged jar on a private database: runs over every source type that can be faked; Parquet samples equal on both jars: uncompressed, snappy, gzip, zstd, LZ4, LZ4_RAW, version 2 pages, and the brotli refusal
- [ ] 5.5 Remove scratch worktrees, containers, images and the private database
