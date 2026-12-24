- `backend/src/test/scala/com/helio/api/routes/pipelines/WideSchemaReadCountsSpec.scala` - task 1.2 whole-parse counts per route family (gated, red on main)
- `backend/src/test/scala/com/helio/api/routes/pipelines/WideSchemaReadFixture.scala` - seeding of wide sources for the specs of this change
- `backend/src/test/scala/com/helio/api/routes/pipelines/WideSchemaHeapSpec.scala` - task 1.3 env-gated heap harness for the D9 runs
- `backend/src/test/scala/com/helio/api/routes/sources/WideSchemaListMeasureSpec.scala` - task 1.4 env-gated list baseline and bucket-statement prototype

## Every changed file (the declaration Delivery's squash checks; the sections below say why)

- `.claude/skills/helio-api-contract/SKILL.md`
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceRequestModels.scala`, `DataSourceResponses.scala`
- `backend/src/main/scala/com/helio/api/routes/AnalysisShells.scala`, `SchemaJsonStream.scala`, `SchemaList.scala`, `SchemaShells.scala`, `SourceListBody.scala`
- `backend/src/main/scala/com/helio/api/routes/patchsets/PatchSetRoutes.scala`, `PatchSetUndoRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineContextAnalyzeRoutes.scala`, `PipelineRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/DataSourcePreviewRoutes.scala`, `DataSourceRoutes.scala`, `SourceConfigEditRoutes.scala`, `SourceListRoute.scala`, `SourcePreviewRoutes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SchemaUnit.scala`, `SourceRowsPool.scala`, `SqlConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/engine/PipelineAnalyzeService.scala`, `ProjectionMeter.scala`, `SchemaReadLimits.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSourceColumns.scala`
- `backend/src/main/scala/com/helio/domain/panels/OutputBindingSpec.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineDriftOps.scala`, `PipelineLastRunOps.scala`, `PipelineRepository.scala`, `PipelineWriteOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceAppendOps.scala`, `DataSourceListPageOps.scala`, `DataSourceReadOps.scala`, `DataSourceRepository.scala`, `DataSourceRowOps.scala`, `DataSourceStoredSchemaOps.scala`, `DataSourceWriteOps.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetApplyForward.scala`, `PatchSetApplyResolvers.scala`, `PatchSetApplyRollback.scala`, `PatchSetApplyService.scala`, `PatchSetApplyTypes.scala`, `PatchSetDataSourceResolvers.scala`, `PatchSetForwardLists.scala`, `PatchSetListReaders.scala`, `PatchSetOutputResolvers.scala`, `PatchSetPipelineResolvers.scala`, `PatchSetPreviewPipelineProjection.scala`, `PatchSetPreviewProjection.scala`, `PatchSetPreviewService.scala`, `PatchSetPreviewSourceProjection.scala`, `PatchSetSourceStates.scala`, `PatchSetTargetFingerprint.scala`, `PatchSetUndoRestorers.scala`, `PatchSetUndoService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/DerivedColumnCharges.scala`, `PipelineAnalyses.scala`, `PipelineAnalyzeProjection.scala`, `PipelineAnalyzeReads.scala`, `PipelineContextAnalyzeReads.scala`, `PipelineCreateDryRun.scala`, `PipelineCreateTransaction.scala`, `PipelineCreateWrites.scala`, `PipelineDriftRead.scala`, `PipelineFullAnalyze.scala`, `PipelineNodeReads.scala`, `PipelineNodeSchemas.scala`, `PipelineProposalAnalyze.scala`, `PipelineRootDryRun.scala`, `PipelineService.scala`, `PipelineStepOwnership.scala`, `ProposalDryRunOps.scala`, `ProposalOutputAnalyses.scala`, `ProposalResolveOps.scala`, `StoredRootSchemas.scala`
- `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala`, `DataSourceRefreshOps.scala`, `DataSourceService.scala`, `README.md`, `SourceConfigEditService.scala`, `SourceListReads.scala`, `StoredSchemaLists.scala`
- `backend/src/main/scala/com/helio/services/workspace/WorkspaceContextPipelineOps.scala`, `WorkspaceContextService.scala`, `WorkspaceSearchService.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesDataSourcesSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/InferredSchemaSeamSpec.scala`, `PagingSeamSpec.scala`, `RowCapSeamSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/sources/DataSourceProtocolRedactionSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/SchemaJsonStreamSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantWidePatchSetSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/firstrun/FirstRunStoredRootReadsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetAllOrNothingSpec.scala`, `PatchSetInlineRootFitSpec.scala`, `PatchSetUnitHoldSpec.scala`, `PatchSetWideSourceSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineContextAnalyzeQueryCountSpec.scala`, `StoredRootHeapSpec.scala`, `StoredRootReadCountsSpec.scala`, `StoredSchemaProjectedReadSpec.scala`, `WideSchemaAnalysisBodySpec.scala`, `WideSchemaAnalysisClaimSpec.scala`, `WideSchemaHeapSpec.scala`, `WideSchemaReadCountsSpec.scala`, `WideSchemaReadFixture.scala`, `WideSchemaStepClaimSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/DataSourceRoutesConnectionStaticSpec.scala`, `DataSourceRoutesImageRefreshDeleteSpec.scala`, `DataSourceRoutesRowsAppendSpec.scala`, `DataSourceRoutesSchemaPatchSpec.scala`, `DataSourceRoutesSpec.scala`, `PreviousListAnswerSpec.scala`, `SourceListStatementCountSpec.scala`, `SourceListWideSpec.scala`, `WideSchemaListMeasureSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SchemaUnitOpenForSpec.scala`, `SchemaUnitSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/SchemaChargeEstimateSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/RunRootReadAndBaselineSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/DataSourceRepositoryRowsSpec.scala`, `DataSourceUpsertInferredSchemaSpec.scala`
- `backend/src/test/scala/com/helio/services/patchsets/PatchSetApplyServiceReferencesAndStateSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineCreateInlineSourceCleanupSpec.scala`, `PipelineDriftReadSpec.scala`, `package.scala`
- `backend/src/test/scala/com/helio/services/sources/BigQuerySourceServiceSpec.scala`, `CreateSourceEnvelopeSpec.scala`, `DataSourceServiceCsvUrlSpec.scala`, `DataSourceServicePdfAndImageSpec.scala`, `DataSourceServiceRefreshAndTextSpec.scala`, `DataSourceServiceRestartPersistenceSpec.scala`, `DataSourceServiceSpec.scala`, `FeatureFlagSheetsReadSpec.scala`, `FeatureFlagSheetsRunSpec.scala`, `GcsSourceServiceSpec.scala`, `GoogleSheetsRefreshSpec.scala`, `GoogleSheetsSourceFlowSpec.scala`, `RestSourceConstructionSiteSpec.scala`, `S3SourceServiceSpec.scala`, `SchemaInferenceRegressionSpec.scala`, `SchemaSaveChargeSpec.scala`, `SheetsConfigEditDerivationSpec.scala`, `SheetsDerivationFixture.scala`, `SourceConfigEditReinferSpec.scala`, `SqlDirectClaimResidualsSpec.scala`, `StoredSchemaListsSpec.scala`, `StoredSchemaReadSiteSpec.scala`, `StoredSchemaSizeCountsSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/AnalysisResponses.scala`, `PagingRunHarness.scala`, `StoredColumns.scala`, `StoredReadStubs.scala`

## Stage 2 (tasks 2.1 to 2.3, the own-charges part of 2.5b)

Main code, under `backend/src/main/scala/com/helio/`:

- `infrastructure/persistence/sources/DataSourceRepository.scala` - the row and `*` carry no column list
- `infrastructure/persistence/sources/DataSourceStoredSchemaOps.scala` - set-based size and projected read, three scopes, explicit whole-column read
- `infrastructure/persistence/sources/DataSource{Read,Write,Row,Append}Ops.scala` - explicit insert projection; writes answer the list they wrote; run fallback explicit
- `infrastructure/persistence/pipelines/PipelineWriteOps.scala` - the deleted ownership-only read
- `domain/model/DataSourceColumns.scala` - new: attach a list to a source
- `domain/engine/SchemaReadLimits.scala` - `OrdinaryLists` floor
- `domain/connectors/SchemaUnit.scala`, `SourceRowsPool.scala` - `openFor`, own-charges rule
- `services/sources/StoredSchemaLists.scala` - new, replaces `services/pipelines/StoredRootSchemas.scala`
- `services/pipelines/PipelineCreate{Writes,Transaction,DryRun}.scala`, `PipelineRootDryRun.scala`, `PipelineStepOwnership.scala`, `ProposalDryRunOps.scala`, `ProposalResolveOps.scala`, `services/patchsets/PatchSetPipelineResolvers.scala`, `PatchSetPreviewPipelineProjection.scala` - create and dry-run callers, secondaries in the roots' claim
- `services/pipelines/Pipeline{AnalyzeReads,ContextAnalyzeReads,NodeReads,NodeSchemas,ProposalAnalyze}.scala`, `services/sources/{DataSourceService,DataSourceRefreshOps,SourceConfigEditService,CreateSourceEnvelope}.scala`, `services/patchsets/PatchSet{DataSourceResolvers,ApplyForward,ApplyRollback,PreviewSourceProjection,TargetFingerprint,UndoRestorers}.scala` - list consumers read through `StoredSchemaLists.attached` (not claimed yet; tasks 2.4 to 2.8)
- `api/protocols/sources/DataSourceResponses.scala` - `fromDomain(ds, columns)`
- `api/routes/sources/{DataSourceRoutes,DataSourcePreviewRoutes,SourceConfigEditRoutes,SourcePreviewRoutes}.scala` - name the list
- `services/sources/README.md`

Tests: new `StoredSchemaListsSpec`, `SchemaUnitOpenForSpec`, `testsupport/StoredColumns` (the one helper for reading a stored list);
`StoredSchemaProjectedReadSpec` rewritten for the set-based reads; `StoredReadStubs` stubs them; `WideSchemaReadCountsSpec` un-gated (all
families read 0).

### Test assertions that changed, and why

- `SchemaUnitSpec`, `SchemaSaveChargeSpec`: a charge the request could not fit even alone is now too wide (422), not busy (design D4 own charges). `SchemaSaveChargeSpec` keeps its busy cases with another holder in the pool, and gains a too-wide one.
- `FirstRunStoredRootReadsSpec`: a persona CSV's list is of ordinary size, so a nearly full pool no longer refuses the click (201, was 503); design D3. Its second example is merged into that one.
- `StoredRootReadCountsSpec`: the instrument example uses the explicit whole-column read, since no row read parses any more.
- `PipelineContextAnalyzeQueryCountSpec`: six more statements (one precount and one read per scope, each with its `set_config` in user context); the count stays independent of the number of pipelines.
- `PipelineCreateInlineSourceCleanupSpec`: the injected fault moved from `findByIdInternal` to the secondary's list precount; the message text follows.
- `RestSourceConstructionSiteSpec`: the excluded row-mapper line's text no longer ends in `row.inferredSchema`.
- `SheetsConfigEditDerivationSpec` (flag off): the list is now checked to be still there, and config and `updated_at` are compared as before.
- `DataSourceServiceCsvUrlSpec`: one added assertion that the list before the failed refresh is not empty.
- Every other spec that read `.inferredSchema` off a stored source reads it through `StoredColumns`, assertions unchanged.

## Stage 3 (tasks 2.4 to 2.5b)

Main code, under `backend/src/main/scala/com/helio/`:

- `domain/engine/ProjectionMeter.scala`, `PipelineAnalyzeService.scala` - per-node charge hook for the projection
- `domain/connectors/SchemaUnit.scala` - `capacity`
- `domain/model/DataSourceColumns.scala`, `api/protocols/sources/DataSourceResponses.scala`, `infrastructure/persistence/sources/DataSourceRepository.scala` - the S3 source follows the change
- `domain/panels/OutputBindingSpec.scala` - bindability verdict without the column lists
- `infrastructure/persistence/pipelines/PipelineDriftOps.scala` (new), `PipelineRepository.scala`, `PipelineLastRunOps.scala` - drift compared in SQL; canonical-type SQL shared
- `infrastructure/persistence/sources/DataSourceStoredSchemaOps.scala` - the precount reports the row version
- `services/sources/StoredSchemaLists.scala` - `heldBy`, the plan for admission
- `services/pipelines/PipelineFullAnalyze.scala`, `PipelineDriftRead.scala`, `DerivedColumnCharges.scala`, `PipelineAnalyses.scala`, `ProposalOutputAnalyses.scala` (new) - full analyze split out; drift; derived charges; domain results
- `services/pipelines/Pipeline{AnalyzeReads,AnalyzeProjection,ContextAnalyzeReads,NodeReads,NodeSchemas,ProposalAnalyze,Service}.scala` - claimed reads, admission
- `services/workspace/WorkspaceContext{Service,PipelineOps}.scala`, `WorkspaceSearchService.scala` - batched read, 20,000-column rule
- `services/patchsets/PatchSet{ApplyResolvers,OutputResolvers}.scala` - the request's unit reaches the Output check
- `api/routes/AnalysisShells.scala`, `SchemaList.scala` (new), `SchemaShells.scala`, `SchemaJsonStream.scala` - analysis bodies streamed from the vectors
- `api/routes/pipelines/{PipelineRoutes,PipelineContextAnalyzeRoutes}.scala`, `api/ApiRoutesTree.scala` - `schemaHold`

Tests: new `WideSchemaAnalysisClaimSpec`, `WideSchemaAnalysisBodySpec`, `PipelineDriftReadSpec`, `testsupport/AnalysisResponses` (materialises a domain
result for specs that assert on the response value); `WideSchemaReadFixture` seeds chains and baselines; shims in `services/pipelines/package.scala`.

Assertions changed: `StoredSchemaProjectedReadSpec` ignores the new row version in two size comparisons; `SchemaJsonStreamSpec` builds its list through
`SchemaShells.inferredList`; `S3SourceServiceSpec` names the list each response answers with.

## Stage 4 (tasks 2.6 to 3.5)

Main code, under `backend/src/main/scala/com/helio/`:

- `infrastructure/persistence/sources/DataSourceListPageOps.scala` (new), `DataSourceRepository.scala`, `DataSourceStoredSchemaOps.scala` - list page transaction, counts per batch, batch read at the counted version
- `services/sources/SourceListReads.scala` (new), `DataSourceService.scala` - ordinary page strict, wide page batched under one claim
- `api/routes/SourceListBody.scala` (new), `api/routes/sources/{SourceListRoute (new),DataSourceRoutes,SourceConfigEditRoutes}.scala` - streamed list and rename bodies
- `services/sources/{DataSourceRefreshOps,SourceConfigEditService,CreateSourceEnvelope}.scala`, `api/routes/sources/DataSourcePreviewRoutes.scala` - previous list claimed; saved-but-503
- `services/sources/StoredSchemaLists.scala` - `held`, `HeldColumns`; `attached` and `uncharged` removed
- `services/patchsets/PatchSetSourceStates.scala` (new), `PatchSet{DataSourceResolvers,ApplyResolvers,OutputResolvers,PipelineResolvers,ApplyForward,ApplyRollback,ApplyService,PreviewProjection,PreviewSourceProjection,TargetFingerprint,UndoRestorers,UndoService}.scala`, `api/routes/patchsets/PatchSetUndoRoutes.scala`
- `services/pipelines/{PipelineNodeSchemas,PipelineRootDryRun}.scala` - held lists used as they are
- `domain/connectors/SchemaUnit.scala` (`openForState`, `discardingStates`, `releaseSchemaCharges`), `domain/engine/SchemaReadLimits.scala` (batch limits), `api/protocols/sources/DataSourceRequestModels.scala` (`InferredFieldResponse.of`), `api/ApiRoutesTree.scala`
- `.claude/skills/helio-api-contract/SKILL.md`

Tests: new `SourceListWideSpec`, `PreviousListAnswerSpec`, `SourceListStatementCountSpec`, `PatchSetWideSourceSpec`, `WideSchemaStepClaimSpec`,
`StoredSchemaReadSiteSpec`; `SchemaUnitOpenForSpec` gains the state-charge case; `WideSchemaHeapSpec` gains the patch-set scenarios.

Assertions changed: `StoredSchemaListsSpec`'s two cases for the removed unclaimed read are replaced by cases for `held` and `HeldColumns`.

## Stage 5 (rulings on the two stop points)

- `infrastructure/persistence/sources/DataSourceListPageOps.scala` - a list over 20,000 columns is only measured by length; dynamic segments; whole lists batched; `CutSql` gone
- `infrastructure/persistence/sources/DataSourceStoredSchemaOps.scala` - the precount expands each list once
- `services/sources/SourceListReads.scala`, `api/routes/SourceListBody.scala` - constant charge, segment stream, `claimOne`
- `services/sources/DataSourceService.scala`, `api/routes/sources/SourceConfigEditRoutes.scala` - `renameWithColumns` claims before the name is saved
- `api/routes/patchsets/{PatchSetRoutes,PatchSetUndoRoutes}.scala` - `schemaHold`, so the unit is held until the response is marshalled
- Tests: new `StoredSchemaSizeCountsSpec`; `SourceListWideSpec` (segments, bad entry in a wide list, rename refusal); `WideSchemaHeapSpec` (`patch-apply3`);
  `WideSchemaListMeasureSpec` (precount timing). `StoredSchemaReadSiteSpec`'s count for the precount file is 4, was 6.
- Red run for the rename: `red-evidence/t51-rename-claim-red.txt` (commit 53571cde8).

Assertion changed in stage 5: `PipelineContextAnalyzeQueryCountSpec` - the precount's label is now `select data_sources(row)` (was `select jsonb_array_elements(row)`);
the statement counts are unchanged.

## Review round 1 (evaluation-1.md)

- `services/sources/SourceListReads.scala` - a list is read in segments when its names alone exceed a batch, not only its columns (design D5 says so)
- `services/patchsets/PatchSetApplyForward.scala` - indent only
- Tests: `SourceListWideSpec` (10,000 columns of 500-character names: list and rename, every read within the name bound; red run
  `red-evidence/t61-long-names-red.txt`); new `PatchSetUnitHoldSpec` (preview, apply and undo give the charge back from inside `schemaHold`; all three red
  with the routes on `scoped`, `evidence/s6-mut-routes-back-to-scoped.txt`).
- Left: concise analyze, `validate-expression` and the Output check project with no meter (outside the spec; to name in the PR); an ordinary 200-source page
  costs about 44 ms more than main (138 against 94 ms, 6 statements against 3; to name in the PR).

## Final gate round 1 (skeptic-final-1.md): a refused request of several writes leaves nothing half done

- `services/patchsets/{PatchSetUndoService,PatchSetUndoRestorers,PatchSetSourceStates}.scala` - undo holds every data-source restore's list before it restores anything
- `services/patchsets/PatchSetForwardLists.scala` (new), `PatchSetApplyService.scala`, `PatchSetApplyForward.scala`, `PatchSetPreviewService.scala` - apply holds
  later creates' lists before its first write; preview gives the same too-wide verdicts from the counts, reading nothing
- `domain/connectors/SchemaUnit.scala` - `fitsAlone`
- `services/patchsets/{PatchSetPipelineResolvers,PatchSetApplyTypes,PatchSetOutputResolvers}.scala` - a create records what its inline fetched roots took

Every request of several writes that this change made refusable, and why a refusal leaves nothing half done:

| request | why | test |
| --- | --- | --- |
| patch-set undo | all lists claimed after the conflict check, before the first restore (was: half done; fixed) | `PatchSetAllOrNothingSpec` (full pool; grown source), `PatchSetWideSourceSpec` |
| patch-set apply, pipeline create | lists held before the first write (was: a delete applied, then refused; fixed) | `PatchSetAllOrNothingSpec` (existing root; inline root) |
| patch-set apply, Output create | no claim on the forward pass; the column check is in resolve | `PatchSetWideSourceSpec` (three Output creates) |
| patch-set apply, data-source edits | the state is held by resolve; the forward write claims nothing | `PatchSetWideSourceSpec` |
| patch-set rollback | takes no claim: it writes names and states already held | `PatchSetWideSourceSpec` states; no claim call in `PatchSetApplyRollback` |
| pipeline create and proposal apply | the claim precedes the pipeline write; inline sources are removed | `StoredRootClaimSpec` ("leaving nothing behind", busy and too wide), `SchemaUnitRunClaimRouteSpec` (run claim rolled back) |
| combined proposal apply | the pipeline phase comes first, the same path | `StoredRootClaimSpec` (`POST /api/proposals/apply`, busy and too wide) |
| first-run build | persona lists are of ordinary size: no claim | `FirstRunStoredRootReadsSpec` (nearly full pool, 201) |
| assistant apply | runs one of the applies above; its stale check writes nothing | as above |

Red runs: `red-evidence/t71-all-or-nothing-red.txt` (the single-edit case; its other failures are that case leaving the pool limited),
`t72-all-or-nothing-red.txt`, `t73-inline-root-red.txt`.

## Evaluation 3: a set with an inline root is judged whole

- `services/patchsets/PatchSetForwardLists.scala` - one sum before the first write (kept plus the most held for one step), the same for preview and apply
- `services/patchsets/PatchSetListReaders.scala` (new) - which sources another edit of the set reads; only those keep a parsed list
- `services/patchsets/{PatchSetSourceStates,PatchSetDataSourceResolvers,PatchSetUndoRestorers,PatchSetApplyResolvers}.scala` - drop the parsed list and give its share back
- `services/patchsets/{PatchSetPipelineResolvers,PatchSetApplyTypes}.scala` - `InlineRootCost` (SQL claim from the request; REST kept and largest build-or-save); too wide at resolve
- `services/patchsets/{PatchSetApplyService,PatchSetPreviewService}.scala` - pass the context
- `domain/connectors/{SchemaUnit,SourceRowsPool}.scala` - `openForState(kept, parsed)`, `stateBytes`, `largestBrief`, `RowsHold.surrender`; `fitsAlone` removed
- `domain/engine/SchemaReadLimits.scala` - `stateCopyBytes`; `domain/connectors/SqlConnectorDriver.scala` - `schemaReadClaimBytes`

Claims the forward pass of an apply can take (replaces the "inline root" part of the table above):

| claim | secured by | test |
| --- | --- | --- |
| inline SQL root's schema read | in the sum from the request's dialect; also checked before the resolve read | `PatchSetInlineRootFitSpec` (every order) |
| inline REST root's build, list and save | in the sum from the dry run's columns (kept lists plus the largest build-or-save) | `PatchSetAllOrNothingSpec` (snug rename; reply too wide; ten small roots) |
| stored lists of a create with Outputs | claimed before the first write | `PatchSetAllOrNothingSpec` |
| static inline root; Output, step, data-source writes; rollback | claim nothing | |
| a run | no create starts one | |
| not covered | SQL rows outgrowing the claim; a REST root of a create with no steps and no Outputs (not fetched before the write) | none, design D7 |

Test expectations that changed: `PatchSetUnitHoldSpec` (the route gives back the copy's charge after marshalling, the parsed list's share earlier).
Red run: `red-evidence/t81-inline-root-fit-red.txt`; mutations (parsed list not dropped, Output-check lists not counted, no SQL check at resolve,
refused reply not mapped), each turning a spec red: `evidence/t83-mutations.txt`.

What main could do that this cannot (all beside a rename of a source with about 657,000 columns): the same set has an inline SQL root AND an Output
(or pipeline create with Outputs) over that source; or it edits a second source of from about 71,000 columns (16-character names), not only a
second source of that size.

Evaluation 4: `SchemaUnit.discardingStates` returns a discarded check's bytes to the pool and restores `stateBytes` and `largestBrief`
(`AssistantWidePatchSetSpec`; red run `red-evidence/t91-assistant-wide-apply-red.txt`); `SchemaReadLimits.stateBothBytes`, with 4- and 8-character
names in `SchemaChargeEstimateSpec` (measured in `evidence/t92-state-both-size.txt`; no charge changes).

Left, to name in the PR: concise analyze, `validate-expression` and the Output check do not charge the lists their steps derive; an ordinary page of 200
sources takes about 44 ms more than main. Left as is: a rename whose source is rewritten three times between the save and the answer's read gets the plain
busy 503 although the name was saved (needs concurrent writes).
