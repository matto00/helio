# Changed files (HEL-583)

## Backend: domain connectors

- `backend/src/main/scala/com/helio/domain/connectors/ObjectMatch.scala` — the `prefix` / `glob` values and the config check
- `backend/src/main/scala/com/helio/domain/connectors/ObjectGlob.scala` — bit-parallel glob matcher and prefix mode
- `backend/src/main/scala/com/helio/domain/connectors/ObjectBucketSession.scala` — the listing seam: refs, pages, typed failures
- `backend/src/main/scala/com/helio/domain/connectors/GcsBucketSession.scala` — GCS object list, stat, pinned read
- `backend/src/main/scala/com/helio/domain/connectors/S3BucketSession.scala` — `ListObjectsV2`, stat, `If-Match` read
- `backend/src/main/scala/com/helio/domain/connectors/S3ListingXml.scala` — StAX parse of a list reply, no DTD
- `backend/src/main/scala/com/helio/domain/connectors/ObjectSelection.scala` — listing to selected objects (HEL-587 seam)
- `backend/src/main/scala/com/helio/domain/connectors/ObjectUnionRead.scala` — permit, groups, in-order parse, early stop, budget
- `backend/src/main/scala/com/helio/domain/connectors/ObjectRowUnion.scala` — column union, type check, null fill
- `backend/src/main/scala/com/helio/domain/connectors/MultiObjectMessages.scala` — the new curated texts and bounds
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageDriverCore.scala` — union branch for test, infer, fetch, preview
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStoreClient.scala` — `openBucket`
- `backend/src/main/scala/com/helio/domain/connectors/GcsObjectStoreClient.scala` — `openBucket`
- `backend/src/main/scala/com/helio/domain/connectors/S3ObjectStoreClient.scala` — `openBucket`, bucket targets
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala` — plan fields, validation, `preview`
- `backend/src/main/scala/com/helio/domain/connectors/S3ConnectorDriver.scala` — plan fields, validation, `preview`
- `backend/src/main/scala/com/helio/domain/connectors/AwsSigV4.scala` — `canonicalQuery`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorDriver.scala` — `FetchOutcome.objectsRead`
- `backend/src/main/scala/com/helio/domain/connectors/RestRowEstimate.scala` — `tally`, for the null-filled estimate
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — prefix and glob sources

## Backend: engine, model, API, services

- `backend/src/main/scala/com/helio/domain/engine/SchemaInferenceEngine.scala` — the one `join` table and `columnType`
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` — 192 MB union budget, new limit texts, `Object n` prefix
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala` — `objectsRead`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala` — `objectsRead`
- `backend/src/main/scala/com/helio/domain/engine/PipelineEngineTypes.scala` — `objectsRead`
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` — `objectMatch`
- `backend/src/main/scala/com/helio/domain/model/SourceSchemaModels.scala` — `InferredSchema.readNotice`
- `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala` — `TruncatedRead.objectsRead`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala` — `objectsRead` on the wire
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineRunModels.scala` — `objectsRead` on the wire
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` — format arities
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceRequestModels.scala` — `readNotice` on `/infer`
- `backend/src/main/scala/com/helio/api/protocols/sources/GcsSourcePayloads.scala` — `objectMatch` payload and codec
- `backend/src/main/scala/com/helio/api/protocols/sources/S3SourcePayloads.scala` — `objectMatch` payload and codec
- `backend/src/main/scala/com/helio/services/pipelines/PipelineTruncationNotice.scala` — the notice composer, moved and extended
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` — composer moved out
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala` — reads `objectsRead` back
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSupport.scala` — stores `objectsRead`
- `backend/src/main/scala/com/helio/services/pipelines/README.md` — names the composer
- `backend/src/main/scala/com/helio/services/sources/CreateSourceEnvelope.scala` — `readNotice` into `rowCapNotice`
- `backend/src/main/scala/com/helio/services/sources/SourceRefreshPreviewOps.scala` — `readNotice` in the infer response
- `backend/src/main/scala/com/helio/services/sources/SourceGcsOps.scala` — preview through the core
- `backend/src/main/scala/com/helio/services/sources/SourceS3Ops.scala` — preview through the core

## Backend tests

- `backend/src/test/scala/com/helio/domain/connectors/ObjectStorageSingleObjectGuardSpec.scala` — single-object guards
- `backend/src/test/scala/com/helio/domain/connectors/MultiObjectReadSpec.scala` — red-first driver specs
- `backend/src/test/scala/com/helio/domain/connectors/MultiObjectHarness.scala` — their harness
- `backend/src/test/scala/com/helio/domain/connectors/AwsSigV4QuerySpec.scala` — published query vectors
- `backend/src/test/scala/com/helio/domain/connectors/FakeBucket.scala` — in-memory bucket
- `backend/src/test/scala/com/helio/domain/connectors/ObjectGlobSpec.scala` — glob semantics and cost
- `backend/src/test/scala/com/helio/domain/connectors/ObjectListingSpec.scala` — list replies
- `backend/src/test/scala/com/helio/domain/connectors/ObjectUnionReadSpec.scala` — groups, bounds, permit
- `backend/src/test/scala/com/helio/domain/connectors/ObjectUnionRowsSpec.scala` — union rows
- `backend/src/test/scala/com/helio/domain/connectors/ObjectUnionHeapSpec.scala` — opt-in heap measurement
- `backend/src/test/scala/com/helio/domain/connectors/ObjectStorageReadSpec.scala` — fake implements `openBucket`
- `backend/src/test/scala/com/helio/domain/connectors/ObjectStorageLatePermitSpec.scala` — fake implements `openBucket`
- `backend/src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala` — extended to listing
- `backend/src/test/scala/com/helio/domain/connectors/S3NoAmbientCredentialsSpec.scala` — extended to listing
- `backend/src/test/scala/com/helio/domain/connectors/S3SecretLeakSpec.scala` — extended to listing
- `backend/src/test/scala/com/helio/services/pipelines/MultiObjectRunTruncationSpec.scala` — run level
- `backend/src/test/scala/com/helio/services/sources/MultiObjectSourceServiceSpec.scala` — service level

## Frontend

- `frontend/src/features/sources/ui/forms/ObjectPathFields.tsx` — the "Files to read" choice
- `frontend/src/features/sources/ui/forms/ObjectPathFields.test.tsx` — its tests
- `frontend/src/features/sources/ui/forms/GcsSourceForm.tsx` — uses it
- `frontend/src/features/sources/ui/forms/S3SourceForm.tsx` — uses it
- `frontend/src/features/sources/types/gcsSourceConfig.ts` — `objectMatch`
- `frontend/src/features/sources/types/s3SourceConfig.ts` — `objectMatch`
- `frontend/src/features/sources/utils/objectMatchText.ts` — location suffix
- `frontend/src/features/sources/ui/SourceListTable.tsx` — location text
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — location text
- `frontend/src/features/sources/ui/SourceDetailPanel.css` — a long location wraps in the header
- `frontend/src/features/sources/utils/describeSampleLabel.ts` — the label counts the rows held
- `frontend/src/features/sources/utils/describeSampleLabel.test.ts` — its tests
- `frontend/src/features/sources/test/sampleFixtures.ts` — fixtures hold the rows they claim
- `frontend/src/features/sources/ui/SourceSampleLabel.test.tsx` — same
- `frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx` — cause-neutral text
- `frontend/src/features/pipelines/ui/spine/SpineRunStatus.tsx` — cause-neutral text
- `frontend/src/features/pipelines/ui/spine/SpineStepRow.tsx` — cause-neutral text
- `frontend/src/features/pipelines/ui/spine/spineCopy.test.tsx` — cause-neutral text
- `frontend/src/features/pipelines/ui/PipelineDetailPage.spine.test.tsx` — cause-neutral text
- `frontend/src/features/pipelines/ui/RunHistoryModal.test.tsx` — cause-neutral text
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` — cause-neutral text

## Contract, docs, e2e

- `schemas/sources/gcs-source-response.schema.json` — `objectMatch`
- `schemas/sources/s3-source-response.schema.json` — `objectMatch`
- `schemas/sources/create-source-response.schema.json` — `readNotice`, notice text
- `schemas/pipelines/pipeline-run-record.schema.json` — `objectsRead`
- `.claude/skills/helio-api-contract/SKILL.md` — both sources, infer, truncated reads
- `docs/live-draft-preview.md` — the sample label
- `helio-mcp/src/apiTypes/pipelineAnalyze.ts` — `objectsRead` (MCP not deployed)
- `helio-mcp/src/apiTypes/pipelines.ts` — `objectsRead`
- `helio-mcp/src/apiTypes/sources.ts` — `objectMatch`, `readNotice`
- `helio-mcp/src/helioApi/types.ts` — `objectsRead`
- `helio-mcp/src/tools/writeDashboards.ts` — tool text
- `e2e/hel583-multi-object-source.spec.ts` — the forms
- `e2e/hel1628-source-sample-label.spec.ts` — the sample label
