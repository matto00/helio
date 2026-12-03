## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `0f0f66e412b4c8406ee121ade3484c2a77cbbe2f` against the live-resolved base `aa05383c4` (`resolve-review-base.sh`), commits 011ab28bb..0f0f66e41.

### Fresh gate evidence (run by the evaluator, not taken from the executor)

- Backend: full `sbt -J-Xmx3g testFull`, run as 10 weighted shards (`HELIO_TEST_SHARD_INDEX=0..9 HELIO_TEST_SHARD_COUNT=10`, lane DB exported). Every shard exited 0 and `hel1468-guard` reported `failed=0 aborted=0 unreadable=0`. Suites completed across the shards: 19+90+94+95+94+95+95+96+95+96 = 869, which equals the 869 `*Spec.scala` files in `backend/src/test/scala`. All new specs ran: RowCapRunSpec (shard 3), RowCapWritePathsSpec (9), RowCapSeamSpec (7), SourceReadLimitsSpec (1), SqlSourceRowCapSpec (2), LargeReadGateSpec (6), JsonValueScanSpec (5), LargeReadHeapSpec (4). The only canceled tests are pre-existing env-gated measurement tests (`HELIO_MEASURE=1`, the HEL-1630 192 MB probe). The executor's "other packages not run" gap is now closed. The worktree stayed clean afterwards, so the seam fixture was not rewritten.
- LargeReadHeapSpec asserts every opt-in worst case is `<= 192.0` MB in permit (line 191). It passed on this run, which independently re-confirms the D11 measurement (`MaxJsonValues = 750000`, `LargeReadPermits = 1`) on this machine.
- Root: `npm run lint` exit 0, `npm run format:check` clean, `npm run check:helio-mcp-types` clean, root jest (helio-mcp included, `rowCapSeam.test.ts` among them) 109 suites / 1095 tests passed, `check:scala-quality` clean, `check:openspec` clean, `check:schemas` (drift) in sync: 167 schemas, 14 assistant tool surfaces.
- Frontend: no `frontend/**` file changed. The schema consumers (`runHistory.contract.test.ts` reads `pipeline-run-record.schema.json`, where `rowCap` is now required; `restPagination.guard.test.ts`) and every pipelines/sources/run-history suite were run: 72 suites / 610 tests passed. No frontend type had to change. The drift check passes. `TruncatedRead` / `TruncatedReadRecord` in `frontend/src/features/pipelines/types/` omit `rowCap`, as they already omitted `pagesFetched` (HEL-1013 precedent), and the notice is composed on the server.

### Phase 1: Spec Review — FAIL

AC verification:
- AC1 (cap > 1000 returns > 1000 rows): RowCapRunSpec R1, unpaged and paged, 1,500 rows with `rowCap: 2000`, no truncation; a SQL variant in SqlSourceRowCapSpec. PASS.
- AC2 (no override caps at exactly 1000): R2, a 1,001-row fixture gives `rowCount == 1000`, truncated, `rowCap 1000`. PASS.
- AC3 (loud 400, never clamp): verified live against the lane backend (port 9351) via `POST /api/sources` with a connectorId. `rowCap` 25001, 0, `"2000"` and 2000.5 each gave `400 {"message":"rowCap must be an integer from 1 to 25000"}`. `maxResponseBytes` 16777217 and 0 each gave `400 ... from 1 to 16777216`. A SQL source with `rowCap: 25001` gave a 400. A source at the ceilings (25000 / 16777216) gave 201 and echoed both values. RowCapWritePathsSpec covers create (REST connectorId + bare url, SQL), infer and test for SQL and REST, and proposal REST roots. M2 (clamp) is red. PASS.
- AC4 (`truncatedReads` carries the effective cap, live and persisted, and an override is distinguishable from the default): R4 checks the primary and a SECONDARY read, live and persisted, and the notice names `1200-row run cap`. R4 legacy: a persisted entry with no key reads as 1000. RowCapSeamSpec pins the wire in `shared-test-fixtures/row-cap/`, and helio-mcp reads it. PASS.
- AC5 (mutation proof, red arm reachable): reproduced M1 myself in a throwaway detached worktree. With the engine ignoring `rowCap`, RowCapRunSpec has 6 red (R1, R1 paged, R4, R4 secondary, R3b, R6/M11 order) and R2 stays green. PASS.
- AC6 (no new `1000` literal): `git diff` adds only `SourceReadLimits.DefaultRowCap = 1000` plus doc text. `grep -rnw 1000 backend/src/main/scala` shows only that constant and the pre-existing, separately owned constants listed in `evidence/grep-proof.txt`. PASS.

Other checks:
- Tasks all marked done and matching the code: yes, except the D5 test obligation below.
- Scope creep: none. The moves into `SourceConfigs.scala` and `SourceConfigPayloads.scala` are the D8 file-size moves the design required.
- Contracts: the schemas are updated, and the seam test and helio-mcp forwarders are present (M10a-d).
- CONSTRAINTS C1 honored: file-size rule (see Phase 2), red-first evidence and mutation files are committed, and no clamping (M2).

**Issue (spec divergence):** the design and spec require per-source body-limit and permit behaviour on every read path, but only the run path is tested. `design.md` D5 says "R6/M11 cover the run path AND preview (preview of an opt-in source with all permits held fails with the busy error; M11 variant: preview extracts rows after release -> red via an instrumented gate ...)". `specs/source-read-limits/spec.md:57-60` says the limit "bounds the bytes of each 2xx response body ... at every read path (run, create, infer, test, preview, sample)". No test exercises `fetchExtract`, the preview permit, the create/infer body limit, or the ephemeral (bare-url) infer/test limit. I confirmed this by mutation. In a throwaway worktree at HEAD, I applied four mutations at once:
1. `RestApiConnectorDriver.fetchExtract` reads at `issuer.defaultLimit` with no permit.
2. `inferSchema` reads at `issuer.defaultLimit`.
3. `inferSchemaForConnector` reads at `issuer.defaultLimit`.
4. `RestEphemeral.from` drops `maxResponseBytes` (sets it to `None`).

I then ran `testOnly com.helio.domain.connectors.* com.helio.services.sources.* com.helio.api.routes.sources.* RowCapRunSpec RowCapSeamSpec SourceReadLimitsSpec`: 89 suites, 1521 tests, **0 failed**. All four mutations survive. Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1012/mutB.log`. The production code for these paths reads correctly today: I checked it by reading the code, and a live preview of an opt-in source releases its permit, since three back-to-back previews returned in under 0.14 s each. But a regression in any of them would ship green, including the motivating case (creating the 14.6 MB Sleeper source infers through `inferSchema` / `inferSchemaForConnector`).

### Phase 2: Code Review — FAIL

- Canonical code quality: no inline FQNs (`check:scala-quality` clean), lint and format clean.
- File-size rule (C3), checked with `wc -l` against the base for every changed file:
  - No already-over-400 file grew: `DataSourceProtocol` 833 -> 653, `model.scala` 1003 -> 918, `InProcessPipelineEngine` 1015 -> 1010, `SourceService` 529 -> 511. `AssistantProposalToolSchemas` 655, `PipelineProtocol` 452 and `PipelineProposalService` 711 are unchanged. The two test files over 400 are unchanged.
  - No file grew past 400: the largest is `RestApiConnectorDriver` 373 -> 395.
  - New files are all under 400.
- DRY / single definition: every limit lives in `SourceReadLimits`, and the moved payloads are byte-preserving moves. The `-M -C` stat shows deletions balanced by the new files.
- Error handling: a stored out-of-range `rowCap` fails the read as `SourceReadLimitException`, which is surfaced curated (R3b). Busy and value-budget errors are curated on the run path. The permit gate releases exactly once on success, failure and a synchronous throw (LargeReadGateSpec). I traced the timeout/release race and it is safe: the waiter is dequeued under the lock and settled with `trySuccess`.
- Security: the scan never decodes or echoes the body, and the error messages carry no body or credential.
- Tests meaningful: **FAIL**. This is the same gap as in Phase 1: four mutations in new production code (read-path body limit and permit on preview, create/infer and ephemeral infer) survive the whole relevant test set.
- No dead code or TODOs. No over-engineering.

### Phase 3: UI Review — PASS

Triggered by `schemas/**` (no `frontend/**` change). Servers were started with `start-servers.sh` (6444/9351, lane DB) and passed `assert-phase.sh servers`. I registered a throwaway lane-DB user and used the shared browser, which had no open dialogs and was on port 6444.
- The happy path works: `/sources` lists sources whose config carries `rowCap` and `maxResponseBytes` (25000 / 16777216), and the source detail page renders.
- The unhappy path is visible: Preview of the opt-in source against a non-JSON upstream shows "Failed to parse JSON response" with Retry. The only console error is that request's 502 resource line, which is expected. There were no warnings and no unhandled exceptions.
- Breakpoints were not resized: no layout or component code changed.
- Servers were stopped with `stop-servers.sh` (`STOPPED ports=6444,9351`), and the browser was returned to `about:blank`.

### Overall: FAIL

### Change Requests

1. **Add tests that exercise the per-source body limit and the large-read permit on the non-run read paths, as design D5 and the source-read-limits spec require.** Use the existing `PagingRunHarness` stub bodies, such as `/body9mib` and an injected `LargeReadGate`. Each new test must turn red under the matching mutation listed below, and the evidence goes in `evidence/mutation-M14*.txt`.
   - (a) **Preview (`SourceService.previewRest` -> `RestApiConnectorDriver.fetchExtract`):**
     - An opt-in source (`maxResponseBytes` 10 MiB) previews a 9 MiB body successfully.
     - With the only permit held, its preview returns the busy error.
     - Mutation to kill: `fetchExtract` replaces `limited(config) { limit =>` with `{ val limit = issuer.defaultLimit`.
     - An instrumented-gate ordering assertion that the head rows are produced before RELEASED, per D5's M11 variant.
   - (b) **Create/infer through a connectorId (`RestApiConnectorDriver.inferSchema`, `inferSchemaForConnector`):**
     - `SourceService` create or `inferRest` of a source with `maxResponseBytes` 10 MiB over a 9 MiB body returns an inferred schema with no `fetchError`.
     - The same source without the field gets the existing oversize error.
     - Mutations to kill: `firstPageForInference(config, resolveContext, issuer.defaultLimit)` in `inferSchema`, and `issuer.issuePage(request, limit = issuer.defaultLimit)` in `inferSchemaForConnector` (inline-root / proposal creation).
   - (c) **Bare-url ephemeral infer/test (`RestEphemeral.from` -> `inferSchemaEphemeral` / `testConnectionEphemeral`) and the proposal-analyze ephemeral root (`PipelineProposalAnalyze.scala:333`):**
     - A raised `maxResponseBytes` admits a 9 MiB body.
     - Mutation to kill: `RestEphemeral.scala:22` `maxResponseBytes = None`. Add a matching mutation for `PipelineProposalAnalyze`'s `maxResponseBytes = ...` if a proposal analyze test harness can reach a stub.

### Non-blocking Suggestions

- `SourceReadStats.rowCap`, `TruncatedRead.rowCap` and `TruncatedReadResponse.rowCap` default to `SourceReadLimits.DefaultRowCap`. Every current constructor passes the cap explicitly (verified by grep), but a future call site that forgets it will silently report 1000. Prefer a required parameter on `TruncatedRead` and `TruncatedReadResponse`. D7 says it is "always present".
- `SourceReadLimits.isLimitError` relies on `err.startsWith("A stored maxResponseBytes")`. A typed `Left` or a dedicated exception would remove the string coupling. Also, the stored-`maxResponseBytes` error does not name the source on the run path: `forSource` only prefixes the value-budget message, unlike the stored-`rowCap` error.
- `AssistantProposalToolSchemas.scala:206` hard-codes "1..25000" and "16 MiB". Interpolating `SourceReadLimits.RowCapCeiling` / `MaxResponseBytesCeiling` would keep the text in step with the constants.
- The spec scenario "A large single document is read when the source opts in" (rowCap 25000, all 11,000 rows, no truncation) is tested as `rowCap` default -> 1000 rows truncated (RowCapRunSpec "admit a Sleeper-shaped document"). Adding `"rowCap":25000` and asserting 11,000 rows and no truncation would match the scenario literally.
- `PipelineProtocol.scala` kept its line count by deleting two blank lines. That is within the rule, but noted.
- The helio-mcp `rowCap?` on the run-record types is optional while the schema marks it required. This is harmless, but the type could be required to mirror the contract.
