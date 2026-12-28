# Changed files

## Backend

- `backend/src/main/resources/db/migration/V172__webhook_incremental_sync.sql` — `skipped_rows`, `heap_bytes`, `source_row_state` with RLS and grant
- `backend/src/main/scala/com/helio/domain/model/StoredRows.scala` — the injected cap, the stored shape and what one read returns
- `backend/src/main/scala/com/helio/domain/model/WebhookSyncMode.scala` — the mode's wire and stored forms
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` — `WebhookSourceConfig.syncMode`
- `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala` — `TruncatedRead.olderRowsDropped`
- `backend/src/main/scala/com/helio/domain/engine/StoredRowsPrice.scala` — the one price of a stored delivery
- `backend/src/main/scala/com/helio/domain/engine/ColumnMerge.scala` — the merged column list and its limits
- `backend/src/main/scala/com/helio/domain/engine/JsonFlattener.scala` — classification under already decided paths; repeated-name count
- `backend/src/main/scala/com/helio/domain/engine/SchemaInferenceEngine.scala` — columns under given map paths, and the null-only ones
- `backend/src/main/scala/com/helio/domain/engine/EnginePreReadOps.scala` — read by stored shape, skipped rows and stored price; price an unpriced delivery
- `backend/src/main/scala/com/helio/domain/engine/PipelineEngineTypes.scala` — `SourceReadStats.olderRowsDropped`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala` — carries it into a secondary source's truncated read
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookStoreOps.scala` — write (replace, or append and trim) and reads
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookModeOps.scala` — incremental create and the mode write
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/WebhookShapeCodec.scala` — the `shape` JSON
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookOps.scala` — arming, counts and token status over several deliveries
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala` — takes the cap
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala` — a rename no longer writes a webhook config
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestService.scala` — parse under the plan, redo on change, `503` after three
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestSettings.scala` — hook between parse and write, for specs
- `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala` — `readIncremental`
- `backend/src/main/scala/com/helio/services/sources/WebhookSyncModeSwitch.scala` — the switch
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala` — `syncMode` is the one webhook config edit
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala` — passes the rows pool to it
- `backend/src/main/scala/com/helio/services/sources/SourceWebhookOps.scala` — create with mode; newest-rows preview
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestTokenService.scala` — `stored` in the status answer
- `backend/src/main/scala/com/helio/services/pipelines/PipelineTruncationNotice.scala` — the dropped-rows clause
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSupport.scala` — `olderRowsDropped` in the run's answer and record
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala` — reads it back
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala` — `syncMode`, `stored`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` — formats
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineRunModels.scala` — `olderRowsDropped`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala` — format
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala` — passes the webhook rows pool and the switch's spec hook
- `backend/src/test/scala/com/helio/...` — thirteen new specs and `WebhookIncrementalFixture`; `RlsPolicyGuardSpec` lists the new table and
  `StoredSchemaReadSiteSpec` the new column-list reads
- `shared-test-fixtures/webhook-stored-rows-cap.json` — the row cap both sides are tested against

## Frontend and e2e

- `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx`, `.css` — the mode choice
- `frontend/src/features/sources/ui/webhook/WebhookStoredRowsPanel.tsx` — mode, stored and dropped rows, the switch
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.tsx` — mode-dependent text, hosts the panel
- `frontend/src/features/sources/ui/webhook/WebhookTokenControls.tsx` — keeps `stored` across token actions
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — passes the mode
- `frontend/src/features/sources/services/dataSourceServiceWebhook.ts`, `types/webhookSourceConfig.ts` — mode and stored rows
- `frontend/src/features/pipelines/types/output.ts` — `TruncatedRead.olderRowsDropped`
- four new Jest files and `e2e/hel606-incremental-sync.spec.ts`

## Merge from main (HEL-2270's stored-JSON rules)

- `backend/src/main/scala/com/helio/domain/model/StoredJson.scala` — `readable`, the U+FFFF rule on its own, for a parse with other limits
- `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala` — `parseStored`, the one parse of stored rows
- `domain/engine/EnginePreReadOps.scala`, `infrastructure/persistence/sources/WebhookShapeCodec.scala`, `api/protocols/sources/WebhookPayloads.scala` — read stored text by that rule
- `backend/src/main/scala/com/helio/services/sources/WebhookSyncModeSwitch.scala` — refuses a stored name that could not be read back
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalStoredJsonSpec.scala`

## Final review fixes

- `domain/engine/PipelineEngineTypes.scala`, `EnginePreReadOps.scala`, `InProcessPipelineEngine.scala`, `PipelineRunSupport.scala` — dropped
  rows no longer set `truncated`; `partial` covers both for the run's notice; spec `WebhookIncrementalPartialSpec`
- `frontend/src/features/pipelines/ui/{TruncatedRowCountBadge,spine/SpineRunStatus,spine/SpineStepRow}.tsx` — partial-mark wording true for
  both causes, and their tests
- `helio-mcp/src/{tools/writeDashboards,helioApi/types,apiTypes/pipelineAnalyze}.ts` — `olderRowsDropped` described and typed

## Contracts and docs

- `schemas/pipelines/pipeline-run-record.schema.json`, `schemas/sources/{patch-data-source-request,webhook-source-response,webhook-token-status-response}.schema.json`
- `.claude/skills/helio-api-contract/SKILL.md`, `backend/src/main/scala/com/helio/domain/connectors/README.md`
- `docs/user-reference-inventory.md`, `docs/dev-data-teardown.md`, `docs/feature-flags.md`

## Full paths not listed above

- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalAppendSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalAutoRunLimitSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalCapSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalColumnsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalGuardSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalPartialSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalRaceSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalReadSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalRedoSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalSwitchRaceSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalSwitchSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIncrementalTrimSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/StoredRowsPriceSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V172IncrementalSyncNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/StoredSchemaReadSiteSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/WebhookIncrementalFixture.scala`
- `e2e/hel606-incremental-sync.spec.ts`
- `frontend/src/features/pipelines/ui/PipelineDetailPage.spine.test.tsx`
- `frontend/src/features/pipelines/ui/RunHistory.olderRowsDropped.test.tsx`
- `frontend/src/features/pipelines/ui/RunHistoryModal.test.tsx`
- `frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx`
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx`
- `frontend/src/features/pipelines/ui/spine/SpineRunStatus.tsx`
- `frontend/src/features/pipelines/ui/spine/SpineStepRow.tsx`
- `frontend/src/features/sources/types/webhookSourceConfig.ts`
- `frontend/src/features/sources/types/webhookStoredRowCap.test.ts`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.css`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.syncMode.test.tsx`
- `frontend/src/features/sources/ui/webhook/WebhookStoredRowsPanel.test.tsx`
- `helio-mcp/src/apiTypes/pipelineAnalyze.ts`
- `helio-mcp/src/apiTypes/pipelines.ts`
- `helio-mcp/src/helioApi/types.ts`
- `helio-mcp/src/tools/writeDashboards.ts`
- `schemas/sources/patch-data-source-request.schema.json`
- `schemas/sources/webhook-source-response.schema.json`
- `schemas/sources/webhook-token-status-response.schema.json`
