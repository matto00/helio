# Inventory of reads of `data_sources` (task 1.1)

Taken from the code on base 4d3988e12. Paths are under `backend/src/main/scala/com/helio/`; line numbers are of that base.
"Whole parse" means the column mapper `schemaFieldsColumnType` parses the whole `inferred_schema` JSONB. It runs for every
result row that goes through `DataSourceTable.*` (`DataSourceRepository.scala:307`).

## Planned classes

| Class | Meaning (design.md) |
| ----- | ------------------- |
| P     | The list is not used. The list-free row projection (D1) fixes it, with no change at the caller. |
| C     | The list is used. Projected read, claimed above the floor (D2 to D4). |
| L     | The list goes into the sources list or rename response. Bounded stream (D5). |
| R     | The previous list goes into a refresh or config-edit response (D6). |
| H     | Patch-set data-source edit: read once, held for the request (D7). |
| W     | The list returned is the one the same statement or request wrote (D1: "row ops return the list they just wrote"). |
| S     | SQL only or a projection of other columns; never parses the list. No change. |
| F     | Bad-shape fallback: keeps reading the column explicitly and fails as today (D1). |

## Repository reads (`infrastructure/persistence`)

| Method / site | Whole parse | Callers (see next table) |
| ------------- | ----------- | ------------------------ |
| `sources/DataSourceReadOps.scala:17` `findAll` (page of rows) | yes, one per row | sources list, workspace context, assistant search |
| `DataSourceReadOps.scala:52` `findByIdInternal` | yes | ACL resolver, run-time join, Spark join, sample, analyze cost and secondaries, auto-run, create secondaries |
| `DataSourceReadOps.scala:60` `findByIdsOwned` | yes, per row | context-analyze |
| `DataSourceReadOps.scala:74` `findByIdForRunInternal` | only for a badly shaped list (F) | `PipelineRunSupport:133` |
| `DataSourceReadOps.scala:94` `findByIdsInternal` | yes, per row | context-analyze secondaries |
| `DataSourceReadOps.scala:107` `findNameKindsInternal` | no (S) | `ProvenanceService:68,104` |
| `DataSourceReadOps.scala:123` `findByIdOwned` | yes | about 45 sites below |
| `DataSourceReadOps.scala:133` `findByIdOwnedByInternal` | yes | analyze owner view, `PipelineNodeSchemas` |
| `DataSourceReadOps.scala` `findOwnedIds`, `countDatasetRows`, `readRawConfig`, `readCreatedDatasetStamp`, `countRestSourcesReferencing`, `findReferences*` | no (S) | |
| `DataSourceReadOps.scala` `findAllRestApiRawInternal` | yes, every `rest_api` row of every owner (P) | `RestSourceConnectorMigration:94` (startup) |
| `DataSourceStoredSchemaOps` `findByIdOwnedWithoutSchema`, `storedSchemaSizeOwned`, `readStoredSchemaProjectedOwned` | no (S) | HEL-2238 create and apply |
| `DataSourceWriteOps.scala:48` `update` (read-back at :64) | yes (P for rename's write; the response is L) | rename, config edit |
| `DataSourceWriteOps.scala:75` `delete` | no (S: id, type, config) | |
| `DataSourceWriteOps.scala:135` `datasetLaterWork` | no (S) | |
| `DataSourceWriteOps.scala:154` `upsertInferredSchema` | no (read-back without the list, answers with the written one) | refresh and create paths |
| `DataSourceRowOps.scala:74` `replaceRowsAction` read-back | yes (W) | replace rows, dataset refresh, write-backs |
| `DataSourceRowOps.scala:180-195` `recomputeAfterMutation` read-back | yes (W) | patch row, delete row |
| `DataSourceAppendOps.scala:102` `insertAppendedRowsAction` read-back | yes (W) | append, form append, write-backs |
| `DataSourceAppendOps.scala:185` keyed replay read-back | yes (P: nothing reads the list) | keyed form submit replay |
| `DataSourceSchemaOps.scala:28,39,53` declared-schema reads and migration | no (S: `dataset_schema` only) | |
| `DataSourceHostProjection.scala` | no (S: type, config) | assistant host gate |
| `workspace/WorkspaceTeardownRepository.scala:110` (conflict preview) and `:142` (teardown) | yes, every tagged source (P) | `POST /api/workspace/teardown` |
| `pipelines/PipelineRepository.scala:60,75` joins, `PipelineCycleGuard.scala:45`, `PipelineWriteOps` roots | no (S: name / id / owner) | |
| `pipelines/PipelineScheduleRepository.scala:91`, `PipelineRootRepository.scala:98`, `PipelineDraftWrites.scala:94`, `DataSourceRepository.lockSource` | no (S) | |
| `pipelines/PipelineLastRunOps.scala:118` `copyLastSourceSchemaBaseline`, `StoredSchemaTypeWarnings` | no (S: SQL only) | run success |
| `StoredObjectDeletionRepository.scala:127` | no (S: `config`) | object-deletion job |
| `DataSourceRepository.applyPagingObservationsInternal` | no (S: update only) | run |

## Callers that use the columns

| Site | Read | Route / surface | Class |
| ---- | ---- | --------------- | ----- |
| `services/pipelines/PipelineAnalyzeReads.scala:80` roots as caller | `findByIdOwned` | full analyze (assembled through `PipelineAnalyzeProjection:82`) | C (unit) |
| `PipelineAnalyzeReads.scala:104` primary as owner (drift) | `findByIdOwnedByInternal` | full analyze | C |
| `PipelineAnalyzeReads.scala:202` `ownerRootSchemas` | `findByIdOwnedByInternal` | full and concise analyze, non-owner | C |
| `PipelineAnalyzeReads.scala:224-228` roots and secondaries | `findByIdOwned`, `findByIdInternal` | concise analyze | C |
| `PipelineAnalyzeReads.scala:272` `parseBaselineSchema` (`pipelines.last_source_schema`, a copy of the list; not counted by the mapper hook) | `findLastSourceSchemaInternal` | full analyze | C: compared in SQL (D4 drift) |
| `PipelineContextAnalyzeReads.scala:47-48` | `findByIdsOwned`, `findByIdsInternal` | `GET /api/pipelines/context-analyze` | C (batched) |
| `PipelineNodeReads.scala:208-210` | `findByIdOwned`, `findByIdInternal` | capabilities, expression validation | C |
| `PipelineNodeSchemas.scala:36,40` | `findByIdOwnedByInternal` | patch-set Output create/update check (`PatchSetOutputResolvers:143`) | C |
| `PipelineProposalAnalyze.scala:63,227-232` | `findByIdOwned` | `POST /api/pipelines/analyze-proposal` | C |
| `PipelineStepOwnership.scala:93` (`resolveSecondarySourceSchemas`; resolver passed in by `PipelineCreateDryRun:43`, `PipelineCreateTransaction:66`, and the analyze reads) | `findByIdOwned` / `findByIdInternal` | create and dry run secondaries | C (same claim as the roots) |
| `StoredRootSchemas.scala:82` | `findByIdOwned` for a bad shape | create, proposal, patch set | F |
| `services/workspace/WorkspaceContextPipelineOps.scala:51` -> `analyze` per pipeline | analyze reads | `GET /api/workspace/context`, refinement grounding, dashboard authoring | C (batched, 20,000-column rule) |
| `WorkspaceSearchService.pipelineDetail` (`buildPipeline` + a second `analyze`) | analyze reads | assistant pipeline detail | C (analyze once) |
| `api/routes/sources/DataSourceRoutes.scala:148` | `findAll` | `GET /api/data-sources` | L |
| `api/routes/sources/SourceConfigEditRoutes.scala:35` (`DataSourceService:204-221`, `update`) | `findByIdOwned`, `update` | rename `PATCH /api/data-sources/:id` | L (one source) |
| `DataSourceRefreshOps.scala:29` and its responses at `:148,187,231,279`; `DataSourcePreviewRoutes:60,62` | `findByIdOwned` | refresh of CSV, text, PDF, image (previous list); dataset refresh answers the written list | R / W |
| `SourceConfigEditService.scala:52,151,174` | `findByIdOwned`, `update` | config edit `PATCH /api/data-sources/:id` | R |
| `CreateSourceEnvelope.scala:119,129` (`:132` uses the written list) | the source in hand | create and config-edit re-read failure | R |
| `services/patchsets/PatchSetDataSourceResolvers.scala:35,58` (states at `:40,63`) | `findByIdOwned` | patch-set preview/apply data-source update and delete | H |
| `PatchSetPreviewSourceProjection.scala:31,44` | the resolved source | preview after-state | H |
| `PatchSetApplyForward.scala:64,74` | `update` / `createStatic` result | apply resulting state | H (64), W (74) |
| `PatchSetApplyRollback.scala:129` | `update` result | rollback state | H |
| `PatchSetUndoRestorers.scala:96` | `update` result | undo | H (own claim) |
| `PatchSetUndoConflictCheck.scala:216` | `findByIdOwned` | undo conflict check (compares the name only; corrected in stage 2) | P |
| `PatchSetTargetFingerprint.scala:58-59` | the resolved source | preview and apply fingerprints | H (digest fed piecewise) |
| `ProposalResolveOps.scala:111,115` | the source just created | proposal apply inline roots | W |
| `PipelineRootWrites.scala:75` | `createStatic` result | create with an inline dataset root | W |
| `DataSourceRoutes.scala:264-389` | created source | create routes | W |
| `api/routes/sources/SourcePreviewRoutes.scala:133` | `upsertInferredSchema` result | `POST /api/sources/:id/refresh` | W |

`DataSourceResponse.fromDomain` callers (each must name its list source under D1's `fromDomain(ds, columns)`):
`api/protocols/sources/DataSourceResponses.scala` (the definition), `DataSourceRoutes.scala:148,264,272,280,288,296,350,363,376,389`,
`DataSourcePreviewRoutes.scala:60,62`, `SourceConfigEditRoutes.scala:35`, `SourcePreviewRoutes.scala:133`,
`SourceConfigEditService.scala:151,174`, `CreateSourceEnvelope.scala:119,129,132`, `ProposalResolveOps.scala:111`,
`PatchSetPreviewSourceProjection.scala:31,44`, `PatchSetApplyForward.scala:64,74`, `PatchSetApplyRollback.scala:129`,
`PatchSetDataSourceResolvers.scala:40,63`, `PatchSetTargetFingerprint.scala:91`, `PatchSetUndoRestorers.scala:96`.

## Callers that never use the columns (class P)

Each loads the whole row, so each parses the whole list today. D1 fixes all of them without a change at the site.

| Site | Read | Surface |
| ---- | ---- | ------- |
| `api/ApiRoutesCoreWiring.scala:142` | `findByIdInternal` | ACL owner resolver for `data-source` |
| `services/sources/DataSourceService.scala:170` | `findByIdOwned` | assistant data-source detail (`WorkspaceSearchService:206`) |
| `DataSourceService.scala:153` via `WorkspaceSearchService:73`, `WorkspaceContextService:119` | `findAll` | assistant search and workspace context data-source entries |
| `DataSourceDeleteOps.scala:32` | `findByIdOwned` | delete |
| `DataSourceRowReadOps.scala:38,54,82,112` | `findByIdOwned` | row list, schema read, aggregate, schema patch |
| `DataSourceRowWriteOps.scala:28,74,116,143,169` | `findByIdOwned` | append, form submit, replace, patch row, delete row |
| `DataSourcePreviewOps.scala:16` | `findByIdOwned` | preview |
| `SourceRefreshPreviewOps.scala:22,76` (then `SourceBigQueryOps`, `SourceGcsOps`) | `findByIdOwned` | `POST /api/sources/:id/refresh`, `GET /api/sources/:id/preview` |
| `SourceSampleService.scala:80,102` | `findByIdOwned`, `findByIdInternal` | source sample (owner and pipeline-scoped) |
| `InlineSourceCleanup.scala:119,161` | `findByIdOwned` | cleanup of an inline source after a failed request |
| `RestSourceConnectorMigration.scala:94` | `findAllRestApiRawInternal` | startup migration |
| `FirstRunDashboardService.scala:55` | `findByIdOwned` | first-run template |
| `services/panels/FormBindingValidator.scala:30,50` | `findByIdOwned` | panel create and update with a form binding |
| `StepReferenceChecks.scala:98` | `findByIdOwned` | step add/update, draft save: secondary ownership |
| `draft/DraftSaveService.scala:142` | `findByIdOwned` | draft save adds a root |
| `PipelineRootWrites.scala:113` | `findByIdOwned` | `POST /api/pipelines/:id/roots` |
| `PipelineCostInputGathering` with `PipelineAnalyzeReads.scala:120`, `AutoRunTriggerService.scala:101` | `findByIdInternal` / `findByIdOwned` | analyze cost verdict, dataset-triggered auto-run |
| `UpsertTargetAnalysis.scala:23`, `domain/steps/UpsertTargetCheck.scala:39` | `findByIdOwned` | upsert-target checks |
| `domain/model/PipelineStep.scala:174` | `findByIdInternal` | run-time join, union and lookup secondary (interactive, scheduled and triggered runs) |
| `spark/SparkJobSubmitter.scala:289` | `findByIdInternal` | Spark join secondary |
| `PatchSetUndoLaterChildren.scala:128`, `PatchSetUndoDatasetLaterWork.scala:64` | `findByIdOwned` | undo checks (names only) |
| `WorkspaceTeardownRepository.scala:110,142` | table rows | tagged teardown |

## Not a source read (listed, measured in 3.2, reported)

`infrastructure/persistence/patchsets/PatchSetApplicationRepository.scala:172` and undo's `convertTo` of the journalled
state hold the journal's own copy of a list (design D7).

## Interim state after stage 2 (tasks 2.1 to 2.3)

No row read parses a list any more. The create and dry-run reads go through `StoredSchemaLists.withLists` (one claim
above the floor, secondaries included). Every other consumer of a list reads it through `StoredSchemaLists.attached`
(projected, NOT claimed yet): analyze (full, concise, context), capabilities and expression validation, Output checks,
analyze-proposal, the sources list, rename, file refresh, config edit, and patch-set data-source edits. Tasks 2.4 to 2.8
move each of these to its claim; `attached` should have no caller left for a claimed class when they are done.

## After stage 3 (tasks 2.4 to 2.5b)

The analysis readers no longer use `StoredSchemaLists.attached`: full analyze, capabilities, `analyze-proposal` and context-analyze hold their lists on
the request's unit and stream their bodies; concise analyze, expression validation and `schemaAtNode` claim and release within the step; the workspace
context and the assistant's pipeline detail use the batched read. `attached` / `uncharged` are left for the sources list, rename, file refresh, config
edit and patch-set data-source edits (tasks 2.6 to 2.8).

The S3 source (HEL-568, merged from main) is one more source kind of the same rows: list-free in `rowToDomain`, `fromDomain(ds, columns)`, its own case
in the response shells and in `DataSourceColumns.attach`. It adds no read of the list: create and refresh answer the list they wrote (W), preview is P,
config edit is R.

## Final state (after tasks 2.6 to 2.8)

No row read carries a list, and no response-bearing read is unclaimed: `StoredSchemaLists.attached` and `uncharged` are removed. Every consumer now:

| Consumer | How it reads and what holds it |
| -------- | ------------------------------ |
| sources list, rename response (L) | `SourceListReads`: ordinary page strict with no claim; else whole lists in batches and wide lists in segments (at most 50,000 columns and 4,000,000 name characters), one constant claim on the request unit, `DataSourceListPageOps`; a rename claims before it saves |
| file refresh previous list (R) | `StoredSchemaLists.held` on the request unit, before anything is written |
| config edit, not data-shaping (R) | the same, before the update |
| config edit after a failed re-read (R: `CreateSourceEnvelope` twice, `SourceConfigEditService` recover) | the inference charge released, then `held`; refusal is the saved-but-503 message |
| patch-set update and delete, undo restore (H) | `PatchSetSourceStates`: read once, `openForState` for list plus JSON copy; later edits and reads of the set use `HeldColumns` |
| patch-set fingerprint (H) | the resolved state itself, hashed piece by piece |
| analysis readers (C) | stage 3, below |
| create, dry run (C) | `StoredSchemaLists.withLists`, lists the set holds passed as written |

Enforced for new code by `StoredSchemaReadSiteSpec` (every select of the column and every `.inferredSchema` read in `backend/src/main`, per file, with a reason)
and `DataSourceResponse.fromDomain(ds, columns)` (a response cannot silently carry an empty list).

Not source reads, still unclaimed (measured in `measurements.md`): the patch-set journal row and its `convertTo` on undo, and the patch-set response body.

## What the count spec drives (task 1.2)

`WideSchemaReadCountsSpec` drives the route families above over a wide source and counts mapper parses. Not driven, with
the reason: the startup migration and the object-deletion job (no request), the dataset-triggered auto-run (debounced,
background), Spark submission (no cluster in tests), first-run (it reads only the narrow source it just created), and the
ACL owner resolver (no route was found that reaches it without also going through a counted read). These are covered by
D1 (the row projection has no list) and by the D8 source-scan guard (task 2.9).
