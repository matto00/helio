## Backend, new

- `backend/src/main/resources/db/migration/V169__add_s3_source_type.sql` - widens the source_type check with `s3`
- `backend/src/main/scala/com/helio/api/protocols/sources/S3SourcePayloads.scala` - request/response payload, redaction, stored codec
- `backend/src/main/scala/com/helio/domain/connectors/AwsSigV4.scala` - pure SigV4 signer and path encoder
- `backend/src/main/scala/com/helio/domain/connectors/S3AccessKey.scala` - validated key, redacted toString
- `backend/src/main/scala/com/helio/domain/connectors/S3ObjectStoreClient.scala` - signed HEAD/GET, URL builder, curated failures
- `backend/src/main/scala/com/helio/domain/connectors/S3ConnectorDriver.scala` - validation, key load, driver
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageDriverCore.scala` - vendor-neutral half extracted from the GCS driver
- `backend/src/main/scala/com/helio/services/sources/SourceS3Ops.scala` - create, infer, test, refresh, preview

## Backend, changed

- `.../domain/connectors/GcsConnectorDriver.scala` - now uses ObjectStorageDriverCore, behaviour unchanged
- `.../domain/connectors/GuardedObjectFetch.scala` - `head`, and `rawTarget` on `get`
- `.../domain/connectors/{ConnectorAuthType,ConnectorBrandRegistry,ConnectorRegistry}.scala`, `README.md` - `access_key`, brand, registry entry, docs
- `.../domain/engine/{EnginePreReadOps,EngineSourceLoadOps,InProcessPipelineEngine,PipelineCostEstimator,SourceReadLimits}.scala` - `s3` kind arms
- `.../domain/features/FeatureFlags.scala`, `.../app/FeatureFlagWiring.scala`, `.../services/auth/AuthRefusal.scala` - `s3Source` flag, readiness, refusal
- `.../domain/model/{DataSource,SourceConfigs}.scala` - `S3Source`, `S3SourceConfig`, kind
- `.../infrastructure/persistence/sources/{DataSourceRepository,DataSourceWriteOps,SourceCredentialLinks}.scala` - `s3` arms and key link
- `.../api/{ApiRoutesPipelineWiring,routes/SchemaShells,routes/sources/SourcePreviewRoutes,routes/sources/SourceRoutes}.scala` - wiring and dispatch
- `.../api/protocols/sources/{DataSourceProtocol,DataSourceResponses}.scala` - formats and redacted response
- `.../services/{patchsets/PatchSetPreviewSourceProjection,pipelines/PipelineRunService}.scala` - `s3` arm / driver pass-through
- `.../services/sources/{DataSourceService,SourceConfigEditService,SourceRefreshPreviewOps,SourceSampleService,SourceService}.scala` - `s3` arms, field and mixin

## Backend tests

- New: `AwsSigV4Spec`, `S3Stub`, `S3ConnectorDriverSpec`, `S3ObjectStoreClientSpec`, `S3NoAmbientCredentialsSpec`, `S3SecretLeakSpec`, `S3RegistrationSpec`, `S3SourceServiceSpec`, `S3SourceRoutesSpec`
- `FeatureFlagPayloadConsistencySpec`, `FeatureFlagSheetsRoutesSpec`, `FeatureFlagTestSupport`, `ConnectorRoutesSpec`, `ConnectorAuthTypeSpec`, `ConnectorBrandRegistrySpec`, `ConnectorRegistrySpec` - exact lists gain `s3` / `s3Source`
- `GcsNoAmbientCredentialsSpec.scala` - the one C6 additive scan-list entry
- `GcsSourceServiceSpec.scala` - its V168 case used `'s3'` as the kind that must be rejected; V169 makes `s3` allowed, so the literal is now `'not_a_kind'`. One literal, no other change

## One aborting request deadline (D3a, security finding on 45615bcc5)

- `.../domain/connectors/GuardedObjectFetch.scala` - `get` and `head` take one deadline over connect, TLS, headers and body; one connection per request with a kill switch on the pinned transport (no shared pool, so no pool retries for GCS or S3)
- `.../domain/connectors/ObjectStorageDriverCore.scala` - a failure after the deadline reports the timeout message
- `.../domain/connectors/{S3ObjectStoreClient,GcsConnectorDriver}.scala`, `README.md` - HEAD passes its remaining time; wording
- New tests: `GuardedObjectFetchDeadlineSpec`, `ObjectStorageLatePermitSpec`, `StallingServer`
- `GcsConnectorDriverSpec.scala` - ONE test changed ("D6 a"), by a DRIVER ruling of 2026-12-23 (coordinator session, not the owner): it asserted that a stalled media request keeps the large-read permit past the deadline, which D3a removes. It keeps the stall and deadline and now asserts the timeout message, the permit free and the connection closed. No other GCS assertion changed. **For the PR body and reviewers.**

## Frontend

- New: `services/dataSourceServiceS3.ts`, `types/s3SourceConfig.ts`, `ui/forms/S3SourceForm.{tsx,css,test.tsx}`
- `types/dataSource.ts`, `ui/AddSourceModalTypes.ts`, `services/{dataSourceService,dataSourceServiceCreate}.ts`, `ui/{brandForms.ts,TestConnectionAffordance.tsx,SourceListTable.tsx,SourceDetailPanel.tsx}`, `utils/labelForKind.ts` - `s3` arms
- `features/connectors/{brandIcons.tsx,connectorBrands.ts,connectorBrands.test.ts}` - `hard-drive` icon, fallback comment
- `SourceBrandPicker.test.tsx`, `SourceDetailPanel.test.tsx` - 11 tiles, redacted s3 source

## Evaluation cycle 1 change requests

- `ui/AddSourceModal.css` (`add-source-modal__wrap`), `ui/forms/{S3SourceForm,GcsSourceForm,BigQueryForm}.tsx`, `BigQueryForm.css` - one footer wrap rule for all three forms (the Cloud Storage form had the same defect); BigQuery's own media rule is replaced by it. No width query (cycle 2 leftover: labels still wrapped just above 430 px; red first: `red-run/red-e2e-footer-440.txt`). The e2e checks 440 and 434 too, and BigQuery at 440
- `ui/forms/objectFormatOptions.ts` - the format list shared by the S3 and Cloud Storage forms; the S3 form uses `extractErrorMessage`
- `services/{dataSourceServiceS3,dataSourceService}.ts` - unused `inferS3Source` and its response type removed (no caller, no test)
- `e2e/hel568-s3-source.spec.ts` - footer check at 440, 434, 430, 390, 360 and 320 px, BigQuery at 440, and one row at 1440 after a stubbed long refusal (red first: `red-run/red-e2e-footer{,-440,-1440}.txt`)

## Evaluation cycle 3

- `ui/AddSourceModal.css` - footer buttons never shrink or wrap their labels, the test message wraps under its button; one row from 480 px, whole-button wrapping below (supersedes the "no width query" wording above)
- `ui/SourceDetailPanel.tsx` - shows an S3 source's custom endpoint
- `GcsConnectorDriverSpec.scala` "D6 (a)" - the permit retake waits 600 ms (was 100), still short of the 1.5 s stall; re-run red on the old fetch

## Unrelated test-isolation fix

- `backend/src/test/scala/com/helio/api/routes/sources/SourceSameHashRequestRoutesSpec.scala` - `postSource` consumes the 201 body. It never did, so four REST creates kept the fixed test user's four JVM-wide schema-unit slots and `DataSourceRoutesRowsAppendSpec` was refused when both ran in one JVM. Red and green: `red-run/{red,green}-same-hash-slot-leak.txt` (the green selection was run at `LOG_LEVEL=WARN` to keep the file smaller)

## Contracts, scripts, e2e, docs

- `schemas/sources/{s3-source-response,data-source,connector-brand-response}.schema.json` - new shape, union arm, auth enum
- `shared-test-fixtures/connector-brands/brands.json`, `shared-test-fixtures/feature-flags/me-*.json` - brand and flag
- `scripts/check-schema-drift/case-classes.mjs` - skips `S3SourceResponse` like its siblings
- `scripts/e2e-backend.sh` - `s3Source=owner`
- `e2e/{hel568-s3-source,hel2181-add-source-brand-tiles,hel2216-feature-flag-sheets-tile}.spec.ts`
- `docs/feature-flags.md`, `.claude/skills/{helio-api-contract,helio-env-vars}/SKILL.md`

## Full path list (every path above, spelled out for the squash guard)

- `.claude/skills/helio-api-contract/SKILL.md`
- `.claude/skills/helio-env-vars/SKILL.md`
- `backend/src/main/resources/db/migration/V169__add_s3_source_type.sql`
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceResponses.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/S3SourcePayloads.scala`
- `backend/src/main/scala/com/helio/api/routes/SchemaShells.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourcePreviewRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourceRoutes.scala`
- `backend/src/main/scala/com/helio/app/FeatureFlagWiring.scala`
- `backend/src/main/scala/com/helio/domain/connectors/AwsSigV4.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthType.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorRegistry.scala`
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/GuardedObjectFetch.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageDriverCore.scala`
- `backend/src/main/scala/com/helio/domain/connectors/README.md`
- `backend/src/main/scala/com/helio/domain/connectors/S3AccessKey.scala`
- `backend/src/main/scala/com/helio/domain/connectors/S3ConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/S3ObjectStoreClient.scala`
- `backend/src/main/scala/com/helio/domain/engine/EnginePreReadOps.scala`
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala`
- `backend/src/main/scala/com/helio/domain/engine/PipelineCostEstimator.scala`
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`
- `backend/src/main/scala/com/helio/domain/features/FeatureFlags.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala`
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/SourceCredentialLinks.scala`
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetPreviewSourceProjection.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala`
- `backend/src/main/scala/com/helio/services/sources/DataSourceService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceRefreshPreviewOps.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceS3Ops.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/FeatureFlagPayloadConsistencySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/SourceSameHashRequestRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/AwsSigV4Spec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorAuthTypeSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorBrandRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/GcsConnectorDriverSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/GuardedObjectFetchDeadlineSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ObjectStorageLatePermitSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/S3ConnectorDriverSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/S3NoAmbientCredentialsSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/S3ObjectStoreClientSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/S3RegistrationSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/S3SecretLeakSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/S3Stub.scala`
- `backend/src/test/scala/com/helio/domain/connectors/StallingServer.scala`
- `backend/src/test/scala/com/helio/services/sources/GcsSourceServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/S3SourceRoutesSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/S3SourceServiceSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala`
- `docs/feature-flags.md`
- `e2e/hel2181-add-source-brand-tiles.spec.ts`
- `e2e/hel2216-feature-flag-sheets-tile.spec.ts`
- `e2e/hel568-s3-source.spec.ts`
- `frontend/src/features/connectors/brandIcons.tsx`
- `frontend/src/features/connectors/connectorBrands.test.ts`
- `frontend/src/features/connectors/connectorBrands.ts`
- `frontend/src/features/sources/services/dataSourceService.ts`
- `frontend/src/features/sources/services/dataSourceServiceCreate.ts`
- `frontend/src/features/sources/services/dataSourceServiceS3.ts`
- `frontend/src/features/sources/types/dataSource.ts`
- `frontend/src/features/sources/types/s3SourceConfig.ts`
- `frontend/src/features/sources/ui/AddSourceModal.css`
- `frontend/src/features/sources/ui/AddSourceModalTypes.ts`
- `frontend/src/features/sources/ui/SourceBrandPicker.test.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.test.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`
- `frontend/src/features/sources/ui/SourceListTable.tsx`
- `frontend/src/features/sources/ui/TestConnectionAffordance.tsx`
- `frontend/src/features/sources/ui/brandForms.ts`
- `frontend/src/features/sources/ui/forms/BigQueryForm.css`
- `frontend/src/features/sources/ui/forms/BigQueryForm.tsx`
- `frontend/src/features/sources/ui/forms/GcsSourceForm.tsx`
- `frontend/src/features/sources/ui/forms/S3SourceForm.css`
- `frontend/src/features/sources/ui/forms/S3SourceForm.test.tsx`
- `frontend/src/features/sources/ui/forms/S3SourceForm.tsx`
- `frontend/src/features/sources/ui/forms/objectFormatOptions.ts`
- `frontend/src/features/sources/utils/labelForKind.ts`
- `schemas/sources/connector-brand-response.schema.json`
- `schemas/sources/data-source.schema.json`
- `schemas/sources/s3-source-response.schema.json`
- `scripts/check-schema-drift/case-classes.mjs`
- `scripts/e2e-backend.sh`
- `shared-test-fixtures/connector-brands/brands.json`
- `shared-test-fixtures/feature-flags/me-all-free.json`
- `shared-test-fixtures/feature-flags/me-all-owner.json`
- `shared-test-fixtures/feature-flags/me-off-free.json`
- `shared-test-fixtures/feature-flags/me-off-owner.json`
- `shared-test-fixtures/feature-flags/me-ownerOnly-free.json`
- `shared-test-fixtures/feature-flags/me-ownerOnly-owner.json`
