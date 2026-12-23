# Site enumeration (task 1.1), re-derived on ed3de9e81

Paths are under `backend/src/main/scala/com/helio`. Status is the route's existing one for a bad config or body (D7).

## Write-path checks (refuse, D2)

| Family | Choke point | Status | Notes |
| -- | -- | -- | -- |
| Step configs (one union of object keys and string leaves) | `PipelineStep.rawConfigProblem` (domain/model/PipelineStep.scala:329), reached only through `StepConfigWritePolicy.ClientWrite`, PipelineCreatePreflight:157, ProposalStructureOps:160, PipelineStepWrites:168 (duplicate) | 422 | `RestorePriorStored` and `validateRawConfig` never run it (C1) |
| Draft-preview step configs | `DraftPreviewStepDecoder.decode` before `domainOf` | 400 | tolerant read path, up to 50 caller configs |
| Draft-preview frame rows | `DraftPreviewRequestDecoder` frame decode via `bad()` | 400 | |
| REST `headers`, `parameters` | `RestApiConfigPayload.build` (write), `validateTuning` (legacy bare-url create, ephemeral infer/test), `PipelineProposalService.paginationProblem` (proposal inline sources) | 400 | edit service reaches it through `SourceConfigValidation.rest` |
| Source `fieldOverrides` | `SourceService.validateRestCreate` (create and dry run), `DataSourceService.createCsv` (multipart `fields`) | 400 | |
| Static dataset columns | `DataSourceService.validateStatic` | 400 | also the proposal dry run |
| Dataset schema edit | `DataSourceRowReadOps.updateDatasetSchema` (field names and `previousName`), before the ownership lookup like `validateUpdate` | 400 | |
| Output `fieldMapping` | `OutputConfigValidation.validateConfig` and `OutputFieldMappingCheck.validate` | 400 | keys are slot names, values are column names |
| Client ids (pipeline create) | `PipelineCreatePreflight.run` | 400 | matches the duplicate-clientId answer (:147) |
| Client ids (proposals) | `ProposalStructureOps` (:136 duplicate-id answer is 400) | 400 | |
| Client ids (draft save) | `DraftStepConfigs`/`DraftDiff` entry | 400 | |

| Shape expand params (keys and string leaves) | `PipelineShapeService.expand`, before `shape.expand` | 422 | the route's existing status for bad params |
| Form panel config `sourceField`s | `FormPanel` `fieldErrors` (create and patch) | 400 | duplicate-name count moved to `java.util` |
| Form submit `values` keys (JSON) | `PanelService.submitForm` | 400 | before the field checks hash them |
| Form submit multipart part names | `PanelRoutes` multipart branch | 400 | before `.toMap` |
| Proposal step configs | `ProposalStructureOps.validateSteps` -> `rawConfigProblem` (validate and apply) | 422 | same path as step create |
| Proposal client ids, analyze route | `PipelineProposalAnalyze.analyzeProposal` via `ProposalClientIds.check` (this route never runs `validateStructure`; added in cycle 2) | 400 | D6's :121 site |
| Draft-preview rows, request-wide | `DraftPreviewRequestDecoder.frameKeysProblem`: the union of row keys across every root, lane and source frame (cycle 2) | 400 | rows each under the limit still collide when the engine unions their keys |
| Draft-save names, trimmed | `DraftCallerNames.names` counts each id as sent and trimmed (cycle 2) | 400 | the planner keys by the trimmed form |

## Decoders that must not degrade (D3)

`DataSourceProtocol:49` and `DataSourceConfigCodec:20` (`jsonFormat16(RestApiConfigPayload)`), `PipelineProposalProtocol` (`ProposalRestApiConfig`), `StepCodecUtil.stringMap` (rename/cast), `ColumnSchemaInference:26,33`.

## Name lists that must not use Scala hashed collections (D4)

LookupStep:92-94, MultiInputSchemaInference:46, AnalyzeSchemaWarnings:148,248, FillNullStep:143, StepSchemaInference:76, AnalyzeWithAiConfig:71, DatasetSchemaMigration:53 (`groupBy(identity)`, two sites), FormPanel:333, PivotMatrixShape:128, SingleRowShape:138, TimeSeriesShape:162, OutputBindingSpec:200, ColumnSchemaInference:18-19, and DraftDiff `groupBy` calls at :163, :206, :285 and :329 (caller-chosen client and step ids; the round-3 skeptic's note 1).

## D4 sites examined in cycle 2

Changed to `java.util` collections or `DistinctNames`: FillNullStep:143 (forward-fill `lastSeen` is a `java.util.HashMap`), `OutputRowsQueryParsing:77` (duplicate filter op: a sorted set of `(column, op)`, reporting the first repeat in request order), plus every site above. `AnalyzeWithAiConfig:72` keeps its first-repeat order through `DistinctNames.repeatedInOrder`.

Examined and left, with the reason:

- `FormSubmission:62,63,151,162,175` and `FormSchemaConsistency:20,53`: `.toMap`/`.toSet` over the stored form config's `sourceField`s (refused on write by the form-panel check above) and over the dataset's declared fields (bounded by HEL-2212's column limit and, for writes, by the static-column and schema-edit checks), and over the submitted `values` (refused first by `PanelService.submitForm`). There is no `groupBy` or `distinct` there. A form config stored BEFORE this change with more than 8 same-hash `sourceField`s is the accepted stored-config residual.
- `LookupStep:90` (`rows.flatMap(_.keys).toSet`): row keys come from a source read (bounded by HEL-2212's same-hash limit at every read) or from a draft-preview frame, whose keys are now bounded across the whole request (`frameKeysProblem`). `JoinColumnNaming.resolveWithKey` builds its own `toSet` from them, so a different collection at this call site would change nothing.

## Found beyond D5

- `RestApiConfigPayload.validateTuning` and `RestEphemeral` carry the bare-url (legacy) paths that never reach `toDomain`; the check goes there too.
- `DataSourceService.createCsv` takes `fieldOverrides` from a multipart part, not the JSON body.
- `PipelineProposalService.paginationProblem` is the shared hook for proposal REST configs (validate, analyze and apply).

## analyze-proposal parity (S3, cycle 2)

`PipelineProposalAnalyze.analyzeProposal` builds each inline static root's schema straight from `staticConfig.columns` (no `validateStatic`) and decodes step configs without `rawConfigProblem`, so `ProposalClientIds.checkAnalyze` refuses (400) more than 8 same-hash names in the client ids, or in ONE union of every static root's column names and every step config's keys and string leaves. Other proposal entry points: validate/apply (`validateStructure`, `validateStatic`, `paginationProblem`) and the combined routes (`CombinedProposalService` calls the same pipeline validate/write) already check; the MCP tools call only these routes.
