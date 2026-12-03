Paths under `backend/src/test/scala/com/helio/` unless stated. Every file listed under "split" is at or under 400 lines.

Split (original kept for the largest group; new files named `<Original><Group>Spec`):
- `testsupport/DraftRaceFixture.scala` — keeps the fixture; the top-level `RaceOrder`/`RaceWriter`/`RaceOutcome` types move out (public API unchanged, the four `DraftSave*Spec` consumers untouched)
- `testsupport/DraftRaceTypes.scala` — new: the race value types (verbatim)
- `domain/steps/AggregateStepSpec.scala`, `AggregateStepPercentileSpec.scala`, `AggregateStepTestSupport.scala` — apply tests; median/percentile/validateRawConfig tests; shared helpers
- `domain/steps/ConvertFormatStepSpec.scala`, `ConvertFormatStepMarkdownSpec.scala`, `ConvertFormatStepFailureSpec.scala`, `ConvertFormatTestSupport.scala` — csv/json + config validation; text/markdown; failure reasons/row shape/engine; shared `cfg`
- `domain/steps/PipelineStepRequiredConfigSpec.scala`, `PipelineStepEnumCoercionSpec.scala`, `PipelineStepKindRegistrySpec.scala`, `PipelineStepRequiredConfigSupport.scala` — RUN/ANALYZE surfaces; enum/numeric coercion; kind registry; shared engine, rows and probes
- `domain/connectors/ReadOnlySqlGuardSpec.scala`, `ReadOnlySqlGuardLexicalSpec.scala`, `ReadOnlySqlGuardCharsAndMessagesSpec.scala`, `ReadOnlySqlGuardSpecSupport.scala` — superset/stacked/denylist/INTO; lexical rules; character set + messages; shared dialects, messages and test registrars (trait)
- `spark/SparkJobSubmitterSpec.scala`, `SparkJobSubmitterSubmitSpec.scala`, `SparkStaticDatasetSupport.scala` — loadDataFrame/execute/applyStep/collectRows; `submit` against EmbeddedPostgres (own class, own lifecycle); shared static-dataset fixture and implicit ec
- `domain/engine/InProcessPipelineEngineTreeWalkSpec.scala`, `InProcessPipelineEngineTreeWalkRootsSpec.scala`, `InProcessPipelineEngineTreeWalkSupport.scala` — executeTree; multi-root and lane path; shared engine and step builders (trait: a `run` helper must overload `Suite.run`)
- `domain/engine/AnalyzeSchemaWarningsSpec.scala`, `AnalyzeSchemaWarningsJoinSpec.scala`, `AnalyzeSchemaWarningsLookupSpec.scala`, `AnalyzeSchemaWarningsTestSupport.scala` — missing field; join key/rename; lookup, ordering and runtime-equality probe; shared builders
- `domain/engine/SchemaInferenceEngineSpec.scala`, `SchemaInferenceEngineWideningSpec.scala`, `SchemaInferenceEngineCsvSpec.scala` — fromJson/inferSchemaFromRows/displayName; recursive merge/widening; CSV
- `domain/engine/ExpressionEvaluatorSpec.scala`, `ExpressionEvaluatorEvaluateSpec.scala`, `ExpressionEvaluatorRefsAndCoalesceSpec.scala`, `ExpressionEvaluatorFunctionsSpec.scala`, `ExpressionEvaluatorTestSupport.scala` — validate/inferType/parseProblem; evaluate; dotted refs + coalesce; numeric functions + supported-function guard; shared `row`
- `domain/engine/PipelineAnalyzeServiceSpec.scala`, `...ComputeAggregateSpec.scala`, `...TextOpsSpec.scala`, `...ReshapeSpec.scala`, `...NodesSpec.scala`, `...GroupByCoverageSpec.scala`, `PipelineAnalyzeServiceTestSupport.scala` — analyze by op group; analyzeNodes; groupby projection + coverage guard; shared field/step/baseSchema (`nodeStep` and `canonicalTypeToRuntimeClass` are each used by one class only, so they stay in it)
- `domain/engine/InProcessPipelineEngineSpec.scala` + `...DatePivotSpec`, `...WindowJoinSpec`, `...UnionLookupSpec`, `...RowOpsSpec`, `...StringOpsSpec`, `...TextCsvSpec`, `...LoadRowsSpec`, `...ConnectorsSpec`, `InProcessPipelineEngineSpecSupport.scala` — per-op behaviour in nine classes; `Connectors` alone owns the EmbeddedPostgres lifecycle and REST stub; the support trait (self-type `HelioRouteTest`, no new implicit ExecutionContext) holds engine, builders and fixtures

Reference updates (one line each; a comment or doc pointer to a test that moved, design D7):
- `backend/src/main/scala/com/helio/domain/engine/AnalyzeSchemaWarnings.scala`, `ExpressionEvaluator.scala`, `PipelineAnalyzeService.scala`, `backend/src/main/scala/com/helio/domain/model/PipelineStep.scala` — scaladoc names the new spec
- `api/protocols/pipelines/PipelineStepConfigCodecSpec.scala`, `api/routes/pipelines/PipelineAnalyzeRoutesSpec.scala`, `domain/engine/NestedJsonFlatteningSymmetrySpec.scala`, `domain/shapes/SingleRowShapeEngineSpec.scala`, `domain/steps/ChunkByTokenCountStepSpec.scala`, `domain/steps/ExtractHeadingsStepSpec.scala`, `domain/steps/SplitTextStepSpec.scala`, `infrastructure/persistence/DatasetRowsReaderBehaviorPreservingSpec.scala`, `infrastructure/persistence/ResourceTagMigrationSpec.scala`, `services/pipelines/PipelineRunServiceSpec.scala` — comment pointers
- `docs/live-draft-preview.md` — line pointer into `ExpressionEvaluatorFunctionsSpec.scala`

Weights:
- `backend/project/test-suite-weights.tsv` — ten replaced suite rows removed, 41 rows added (first pass, design D6)

Evidence: `openspec/changes/split-backend-test-files/evidence/` (baseline-*, after-*, redistribution-table, verbatim-check, line-counts-*).

## Declared touched files (full repo paths, for squash-branch.sh)

- `backend/project/test-suite-weights.tsv`
- `backend/src/main/scala/com/helio/domain/engine/AnalyzeSchemaWarnings.scala`
- `backend/src/main/scala/com/helio/domain/engine/ExpressionEvaluator.scala`
- `backend/src/main/scala/com/helio/domain/engine/PipelineAnalyzeService.scala`
- `backend/src/main/scala/com/helio/domain/model/PipelineStep.scala`
- `backend/src/test/scala/com/helio/api/protocols/pipelines/PipelineStepConfigCodecSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineAnalyzeRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ReadOnlySqlGuardCharsAndMessagesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ReadOnlySqlGuardLexicalSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ReadOnlySqlGuardSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ReadOnlySqlGuardSpecSupport.scala`
- `backend/src/test/scala/com/helio/domain/engine/AnalyzeSchemaWarningsJoinSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/AnalyzeSchemaWarningsLookupSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/AnalyzeSchemaWarningsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/AnalyzeSchemaWarningsTestSupport.scala`
- `backend/src/test/scala/com/helio/domain/engine/ExpressionEvaluatorEvaluateSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/ExpressionEvaluatorFunctionsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/ExpressionEvaluatorRefsAndCoalesceSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/ExpressionEvaluatorSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/ExpressionEvaluatorTestSupport.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineConnectorsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineDatePivotSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineLoadRowsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineRowOpsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineSpecSupport.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineStringOpsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineTextCsvSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineTreeWalkRootsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineTreeWalkSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineTreeWalkSupport.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineUnionLookupSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/InProcessPipelineEngineWindowJoinSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/NestedJsonFlatteningSymmetrySpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceComputeAggregateSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceGroupByCoverageSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceNodesSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceReshapeSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceTestSupport.scala`
- `backend/src/test/scala/com/helio/domain/engine/PipelineAnalyzeServiceTextOpsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SchemaInferenceEngineCsvSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SchemaInferenceEngineSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SchemaInferenceEngineWideningSpec.scala`
- `backend/src/test/scala/com/helio/domain/shapes/SingleRowShapeEngineSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/AggregateStepPercentileSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/AggregateStepSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/AggregateStepTestSupport.scala`
- `backend/src/test/scala/com/helio/domain/steps/ChunkByTokenCountStepSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/ConvertFormatStepFailureSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/ConvertFormatStepMarkdownSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/ConvertFormatStepSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/ConvertFormatTestSupport.scala`
- `backend/src/test/scala/com/helio/domain/steps/ExtractHeadingsStepSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/PipelineStepEnumCoercionSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/PipelineStepKindRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/PipelineStepRequiredConfigSpec.scala`
- `backend/src/test/scala/com/helio/domain/steps/PipelineStepRequiredConfigSupport.scala`
- `backend/src/test/scala/com/helio/domain/steps/SplitTextStepSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/DatasetRowsReaderBehaviorPreservingSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/ResourceTagMigrationSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceSpec.scala`
- `backend/src/test/scala/com/helio/spark/SparkJobSubmitterSpec.scala`
- `backend/src/test/scala/com/helio/spark/SparkJobSubmitterSubmitSpec.scala`
- `backend/src/test/scala/com/helio/spark/SparkStaticDatasetSupport.scala`
- `backend/src/test/scala/com/helio/testsupport/DraftRaceFixture.scala`
- `backend/src/test/scala/com/helio/testsupport/DraftRaceTypes.scala`
- `docs/live-draft-preview.md`
