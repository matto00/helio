# Files modified (HEL-1012)

One line per file; the diff base is `main` at `aa05383c4`.

- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemas.scala` — tool descriptions carry rowCap/maxResponseBytes (same line count)
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProposalProtocol.scala` — ProposalRestApiConfig carries rowCap/maxResponseBytes
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala` — TruncatedReadResponse.rowCap (line count unchanged: two blank lines removed)
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceConfigCodec.scala` — stored decode is type-only (toDomainStored); jsonFormat arities
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` — payloads moved out (D8); jsonFormat8/15; doc comment repointed
- `backend/src/main/scala/com/helio/api/protocols/sources/SourceConfigPayloads.scala` — new: REST/SQL config payloads moved out of DataSourceProtocol.scala (D8); raw rowCap/maxResponseBytes, validateLimits, toDomainStored, toDomainChecked
- `backend/src/main/scala/com/helio/domain/connectors/JsonValueScan.scala` — new: streaming JSON value count (D11), no String and no AST
- `backend/src/main/scala/com/helio/domain/connectors/LargeReadGate.scala` — new: per-instance large-read permit pool (D5)
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` — per-source body limit and the single large-read permit per read (fetch, fetchExtract, infer, ephemeral infer, test); fetchExtract replaces preview's raw fetch
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` — effective body limit parameter; value-count scan between toStrict and parseJson for opt-in reads
- `backend/src/main/scala/com/helio/domain/connectors/RestResponseReads.scala` — countWithinLimit takes the effective limit
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala` — MaxRunRows deleted; effective cap per source via SourceReadLimits.rowCap; SourceReadStats carries rowCap; limit errors raised as SourceReadLimitException
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` — new: the one home of every read limit (DefaultRowCap, ceilings, MaxJsonValues, LargeReadPermits), type/range validators, effective rowCap/bodyLimit readers, SourceReadLimitException
- `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala` — TruncatedRead.rowCap
- `backend/src/main/scala/com/helio/domain/model/model.scala` — config classes moved out (D8)
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` — new: RestApiConfig/SqlSourceConfig/EphemeralRestConfig moved out of model.scala (D8) plus rowCap/maxResponseBytes fields
- `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalAnalyze.scala` — inline SQL root range-checked; inline REST ephemeral root carries the validated body limit
- `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalService.scala` — proposal SQL config range-checked (toDomainChecked)
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala` — persisted truncation entry read with rowCap (legacy default = the pre-change cap); notice recomposed per read
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` — composeTruncationNotice(reads) names each read's own cap
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSupport.scala` — primary read carries its cap; persisted JSON writes rowCap
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunTerminalWrites.scala` — a SourceReadLimitException is reported as is (curated)
- `backend/src/main/scala/com/helio/services/pipelines/ProposalRateLimit.scala` — also validates rowCap/maxResponseBytes of a proposal REST root
- `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala` — rowCapNotice compares against the created source's effective cap
- `backend/src/main/scala/com/helio/services/sources/RestEphemeral.scala` — carries the validated maxResponseBytes
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala` — SampleMax doc comment no longer claims equality with the run cap
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala` — SQL create/infer/test range-checked; bare-url create carries both limits; preview extracts its head inside the permit (fetchExtract)
- `backend/src/test/scala/com/helio/api/protocols/RowCapSeamSpec.scala` — new test: RowCapSeamSpec.scala
- `backend/src/test/scala/com/helio/domain/connectors/JsonValueScanSpec.scala` — new test: JsonValueScanSpec.scala
- `backend/src/test/scala/com/helio/domain/connectors/LargeReadGateSpec.scala` — new test: LargeReadGateSpec.scala
- `backend/src/test/scala/com/helio/domain/connectors/LargeReadHeapSpec.scala` — new test: LargeReadHeapSpec.scala
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineSpec.scala` — MaxRunRows repointed to SourceReadLimits.DefaultRowCap (the same 1000 assertion)
- `backend/src/test/scala/com/helio/domain/engine/SourceReadLimitsSpec.scala` — new test: SourceReadLimitsSpec.scala
- `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceSpec.scala` — MaxRunRows repointed; composeTruncationNotice call sites lose the removed cap argument (assertions untouched)
- `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala` — new test: RowCapRunSpec.scala
- `backend/src/test/scala/com/helio/services/sources/RowCapWritePathsSpec.scala` — new test: RowCapWritePathsSpec.scala
- `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala` — extra stub bodies per path, extra stored config members, injectable large-read gate
- `CLAUDE.md` — API-contract text for the per-source limits
- `helio-mcp/src/apiTypes/pipelineAnalyze.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/apiTypes/pipelines.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/helioApi/sources.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/helioApi.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/helioApi/types.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/tools/pipelinesHandlers.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/tools/restDataSourceSchema.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/tools/rowCapSeam.test.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/tools/writePipelineSteps.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `helio-mcp/src/tools/write.ts` — helio-mcp: forward/accept rowCap and maxResponseBytes, run-record type
- `schemas/pipelines/create-pipeline-request.schema.json` — inline root rowCap/maxResponseBytes
- `schemas/pipelines/pipeline-proposal.schema.json` — config description
- `schemas/pipelines/pipeline-run-record.schema.json` — TruncatedReadResponse.rowCap (required)
- `schemas/sources/data-source.schema.json` — rowCap (REST, SQL) and maxResponseBytes (REST)
- `shared-test-fixtures/row-cap/run-history-row-cap.json` — seam fixture written by RowCapSeamSpec
- `shared-test-fixtures/row-cap/source-list-row-cap.json` — seam fixture written by RowCapSeamSpec

## File-size table (lines, before at `aa05383c4` / after; regenerated at cycle 4)

| file | before | after | note |
|---|---|---|---|
| `CLAUDE.md` | 325 | 326 |  |
| `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemas.scala` | 655 | 655 | already over 400: unchanged |
| `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProposalProtocol.scala` | 285 | 290 |  |
| `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala` | 452 | 451 | already over 400: shrank |
| `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceConfigCodec.scala` | 155 | 155 |  |
| `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` | 833 | 653 | already over 400: shrank |
| `backend/src/main/scala/com/helio/api/protocols/sources/SourceConfigPayloads.scala` | new | 227 |  |
| `backend/src/main/scala/com/helio/domain/connectors/JsonValueScan.scala` | new | 53 |  |
| `backend/src/main/scala/com/helio/domain/connectors/LargeReadGate.scala` | new | 67 |  |
| `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala` | 373 | 395 |  |
| `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala` | 133 | 141 |  |
| `backend/src/main/scala/com/helio/domain/connectors/RestResponseReads.scala` | 49 | 48 |  |
| `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala` | 1015 | 1010 | already over 400: shrank |
| `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` | new | 102 |  |
| `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala` | 73 | 73 |  |
| `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` | new | 96 |  |
| `backend/src/main/scala/com/helio/domain/model/model.scala` | 1003 | 918 | already over 400: shrank |
| `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalAnalyze.scala` | 365 | 357 |  |
| `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalService.scala` | 711 | 711 | already over 400: unchanged |
| `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala` | 259 | 262 |  |
| `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` | 394 | 396 |  |
| `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSupport.scala` | 128 | 129 |  |
| `backend/src/main/scala/com/helio/services/pipelines/PipelineRunTerminalWrites.scala` | 262 | 263 |  |
| `backend/src/main/scala/com/helio/services/pipelines/ProposalRateLimit.scala` | 11 | 14 |  |
| `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala` | 95 | 95 |  |
| `backend/src/main/scala/com/helio/services/sources/RestEphemeral.scala` | 25 | 29 |  |
| `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala` | 180 | 183 |  |
| `backend/src/main/scala/com/helio/services/sources/SourceService.scala` | 529 | 511 | already over 400: shrank |
| `backend/src/test/scala/com/helio/api/protocols/RowCapSeamSpec.scala` | new | 75 |  |
| `backend/src/test/scala/com/helio/domain/connectors/JsonValueScanSpec.scala` | new | 39 |  |
| `backend/src/test/scala/com/helio/domain/connectors/LargeReadGateSpec.scala` | new | 54 |  |
| `backend/src/test/scala/com/helio/domain/connectors/LargeReadHeapSpec.scala` | new | 197 |  |
| `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineSpec.scala` | 2839 | 2839 | already over 400: unchanged |
| `backend/src/test/scala/com/helio/domain/engine/SourceReadLimitsSpec.scala` | new | 125 |  |
| `backend/src/test/scala/com/helio/domain/engine/SqlSourceRowCapSpec.scala` | new | 65 |  |
| `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceSpec.scala` | 2737 | 2737 | already over 400: unchanged |
| `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala` | new | 202 |  |
| `backend/src/test/scala/com/helio/services/sources/RowCapCreateAndSampleSpec.scala` | new | 90 |  |
| `backend/src/test/scala/com/helio/services/sources/RowCapReadPathsSpec.scala` | new | 102 |  |
| `backend/src/test/scala/com/helio/services/sources/RowCapWritePathsSpec.scala` | new | 86 |  |
| `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala` | 223 | 242 |  |
| `helio-mcp/src/apiTypes/pipelineAnalyze.ts` | 158 | 160 |  |
| `helio-mcp/src/apiTypes/pipelines.ts` | 270 | 277 |  |
| `helio-mcp/src/helioApi.ts` | 181 | 185 |  |
| `helio-mcp/src/helioApi/sources.ts` | 308 | 310 |  |
| `helio-mcp/src/helioApi/types.ts` | 124 | 126 |  |
| `helio-mcp/src/runPipelineTruncation.test.ts` | 139 | 149 |  |
| `helio-mcp/src/tools/pipelinesHandlers.ts` | 311 | 314 |  |
| `helio-mcp/src/tools/restDataSourceSchema.ts` | 150 | 164 |  |
| `helio-mcp/src/tools/rowCapSeam.test.ts` | new | 205 |  |
| `helio-mcp/src/tools/write.ts` | 186 | 196 |  |
| `helio-mcp/src/tools/writePipelineSteps.ts` | 108 | 120 |  |
| `schemas/pipelines/create-pipeline-request.schema.json` | 244 | 262 |  |
| `schemas/pipelines/pipeline-proposal.schema.json` | 65 | 65 |  |
| `schemas/pipelines/pipeline-run-record.schema.json` | 180 | 184 |  |
| `schemas/sources/data-source.schema.json` | 374 | 392 |  |
| `shared-test-fixtures/row-cap/run-history-row-cap.json` | new | 29 |  |
| `shared-test-fixtures/row-cap/source-list-row-cap.json` | new | 19 |  |

## Write paths that reject out-of-range values (design D2, verified by grep and by `RowCapWritePathsSpec`)

- `SourceService.validateRestCreate` (connectorId path: `RestApiConfigPayload.toDomain`; bare-url path: `validateTuning`) -> `createRest`, `dryRunRestSchema`, inline roots (`PipelineRootWrites`, `PipelineRootDryRun`)
- `SourceService.validateSqlCreate` (`toDomainChecked`) -> `createSql`, `dryRunSqlSchema`, inline roots
- `SourceService.inferSql`, `testSql` (`toDomainChecked`); `inferRest`, `testRest` (`toDomain` / `RestEphemeral.from` -> `validateTuning`)
- `PipelineProposalAnalyze` SQL (`toDomainChecked`) and REST (`ProposalRateLimit.problem`, `toDomain`); `PipelineProposalService` SQL (`toDomainChecked`), REST (`ProposalRateLimit.problem` via `validateRestConfig`)
- `AssistantToolExecutor`: `test_connection` routes through `SourceService.testRest/testSql` (validated); the verified-config equality compares whole payloads, which now include both fields
- Not independently unit tested: the proposal SQL branches and the AssistantToolExecutor path (they call the same validators the tested paths do).


## Cycle 2 (evaluation-1.md)

- `backend/src/test/scala/com/helio/services/sources/RowCapReadPathsSpec.scala` — new: body limit and permit on preview (`fetchExtract`, busy error, ACQUIRED/request/EXTRACT/RELEASED order), connectorId infer, inline-root dry run, test connection, bare-url infer/test; mutations M14a-h in `evidence/mutation-M14*.txt`
- `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala` — exposes the driver and a `SourceService`; owned connector lookup
- `SourceReadLimits.readLimits` — engine pre-read check names the source for a stored `maxResponseBytes` too; `isLimitError` now matches only the two constant messages (no prefix coupling)
- `TruncatedRead` / `TruncatedReadResponse` — `rowCap` is a required parameter; `SourceReadStats` keeps its default, every REST/SQL construction passes the cap explicitly (engine lines for both branches)
- `AssistantProposalToolSchemas` — ceilings interpolated from `SourceReadLimits` (line count unchanged, 655)
- `RowCapRunSpec` — spec scenario literally (rowCap 25000 plus ceiling body limit, 11,000 rows, untruncated) and the stored `maxResponseBytes` case
- helio-mcp `rowCap` stays optional on the run-record types: `runPipelineTruncation.test.ts:106` builds a read without it and would not compile
- Not covered: `PipelineProposalAnalyze`'s ephemeral root (needs a proposal service wired to a stub; its `maxResponseBytes` comes from `RestApiConfigPayload.validateLimits`, the validator `RowCapWritePathsSpec` covers)
- Cycle 3: `RestEphemeral.build` is the shared config builder for bare-url infer/test and the propose-time root (M14i); AssertionResult unused import removed; helio-mcp run-record rowCap required (fixture gained the field)

## Cycle 4 (skeptic-final-1.md)

- `SourceSampleService`: a `SourceReadLimitException` is returned as `502` (BadGateway) carrying its curated message (chosen over 503 so busy and refusals share one status, like every refused source read); mutation M15
- `RowCapCreateAndSampleSpec`: create round trips (REST bare url plan, REST connectorId stored, SQL stored) and the sample route's three curated errors; mutations M16a-d, M15
- `RestEphemeral.build(payload)` derives the validated body limit itself, so `PipelineProposalAnalyze` and bare-url infer/test restate nothing; mutation M17 (and M14i)

## Declared touched files (orchestrator, reformatted for squash-branch.sh; every path below already appears in the tables above)

- `CLAUDE.md`
- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemas.scala`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProposalProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceConfigCodec.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/SourceConfigPayloads.scala`
- `backend/src/main/scala/com/helio/domain/connectors/JsonValueScan.scala`
- `backend/src/main/scala/com/helio/domain/connectors/LargeReadGate.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestRequestIssuer.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestResponseReads.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala`
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`
- `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala`
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala`
- `backend/src/main/scala/com/helio/domain/model/model.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalAnalyze.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSupport.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunTerminalWrites.scala`
- `backend/src/main/scala/com/helio/services/pipelines/ProposalRateLimit.scala`
- `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala`
- `backend/src/main/scala/com/helio/services/sources/RestEphemeral.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala`
- `backend/src/test/scala/com/helio/api/protocols/RowCapSeamSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/JsonValueScanSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/LargeReadGateSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/LargeReadHeapSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SourceReadLimitsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SqlSourceRowCapSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/RowCapCreateAndSampleSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/RowCapReadPathsSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/RowCapWritePathsSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala`
- `helio-mcp/src/apiTypes/pipelineAnalyze.ts`
- `helio-mcp/src/apiTypes/pipelines.ts`
- `helio-mcp/src/helioApi.ts`
- `helio-mcp/src/helioApi/sources.ts`
- `helio-mcp/src/helioApi/types.ts`
- `helio-mcp/src/runPipelineTruncation.test.ts`
- `helio-mcp/src/tools/pipelinesHandlers.ts`
- `helio-mcp/src/tools/restDataSourceSchema.ts`
- `helio-mcp/src/tools/rowCapSeam.test.ts`
- `helio-mcp/src/tools/write.ts`
- `helio-mcp/src/tools/writePipelineSteps.ts`
- `schemas/pipelines/create-pipeline-request.schema.json`
- `schemas/pipelines/pipeline-proposal.schema.json`
- `schemas/pipelines/pipeline-run-record.schema.json`
- `schemas/sources/data-source.schema.json`
- `shared-test-fixtures/row-cap/run-history-row-cap.json`
- `shared-test-fixtures/row-cap/source-list-row-cap.json`
