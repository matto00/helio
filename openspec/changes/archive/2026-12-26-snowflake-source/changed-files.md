# Changed files

## New: the connector

- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeStatements.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeHttp.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeReplyReader.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeHeldRows.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeTypes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeSqlLexer.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeSqlGuard.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeAccount.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakePrivateKey.scala`
- `backend/src/main/scala/com/helio/domain/connectors/SnowflakeMessages.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/SnowflakeSourcePayloads.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceSnowflakeOps.scala`
- `backend/src/main/resources/db/migration/V175__add_snowflake_source_type.sql`

## Shared code extracted or opened

- `backend/src/main/scala/com/helio/domain/connectors/CountedRows.scala`
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryHeldRows.scala`
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryRowEstimate.scala`
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryTypes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/Pkcs8Pem.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ServiceAccountKey.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ReadOnlySqlGuard.scala`

## Backend wiring

- `backend/build.sbt`
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceResponses.scala`
- `backend/src/main/scala/com/helio/api/routes/SchemaShells.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourcePreviewRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourceRoutes.scala`
- `backend/src/main/scala/com/helio/app/FeatureFlagWiring.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorAuthType.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorRegistry.scala`
- `backend/src/main/scala/com/helio/domain/engine/EnginePreReadOps.scala`
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala`
- `backend/src/main/scala/com/helio/domain/engine/PipelineCostEstimator.scala`
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala`
- `backend/src/main/scala/com/helio/domain/features/FeatureFlags.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSourceColumns.scala`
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
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala`

## Backend tests

- `backend/src/test/scala/com/helio/api/routes/auth/FeatureFlagPayloadConsistencySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorAuthTypeSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorBrandRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeAccountKeySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeConnectorDriverSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeDeadlineSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeDriverSupport.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeLimitsSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeReadOnlyGuardSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeRegistrationSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeReplyReaderSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeSecretLeakSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeStub.scala`
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeTestKeys.scala`
- `backend/src/test/scala/com/helio/services/pipelines/SnowflakePipelineRunSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/SnowflakeSourceRoutesSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/SnowflakeSourceServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/StoredSchemaReadSiteSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala`

## Frontend

- `frontend/src/features/connectors/connectorBrands.test.ts`
- `frontend/src/features/connectors/connectorBrands.ts`
- `frontend/src/features/sources/hooks/useSourcePreview.ts`
- `frontend/src/features/sources/services/dataSourceService.ts`
- `frontend/src/features/sources/services/dataSourceServiceCreate.ts`
- `frontend/src/features/sources/services/dataSourceServiceSnowflake.ts`
- `frontend/src/features/sources/types/dataSource.ts`
- `frontend/src/features/sources/types/fileSourceConfig.ts`
- `frontend/src/features/sources/types/snowflakeSourceConfig.ts`
- `frontend/src/features/sources/ui/AddSourceModalTypes.ts`
- `frontend/src/features/sources/ui/SourceBrandPicker.test.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`
- `frontend/src/features/sources/ui/SourceListTable.tsx`
- `frontend/src/features/sources/ui/TestConnectionAffordance.tsx`
- `frontend/src/features/sources/ui/brandForms.ts`
- `frontend/src/features/sources/ui/forms/SnowflakeForm.css`
- `frontend/src/features/sources/ui/forms/SnowflakeForm.test.tsx`
- `frontend/src/features/sources/ui/forms/SnowflakeForm.tsx`
- `frontend/src/features/sources/utils/labelForKind.ts`

## Contracts, fixtures, e2e and docs

- `schemas/sources/connector-brand-response.schema.json`
- `schemas/sources/data-source.schema.json`
- `schemas/sources/snowflake-source-response.schema.json`
- `scripts/check-schema-drift/case-classes.mjs`
- `scripts/e2e-backend.sh`
- `shared-test-fixtures/connector-brands/brands.json`
- `shared-test-fixtures/feature-flags/me-all-free.json`
- `shared-test-fixtures/feature-flags/me-all-owner.json`
- `shared-test-fixtures/feature-flags/me-off-free.json`
- `shared-test-fixtures/feature-flags/me-off-owner.json`
- `shared-test-fixtures/feature-flags/me-ownerOnly-free.json`
- `shared-test-fixtures/feature-flags/me-ownerOnly-owner.json`
- `e2e/hel2181-add-source-brand-tiles.spec.ts`
- `e2e/hel2216-feature-flag-sheets-tile.spec.ts`
- `e2e/hel542-snowflake-source.spec.ts`
- `docs/feature-flags.md`
- `docs/snowflake-sources.md`
- `.claude/skills/helio-api-contract/SKILL.md`
- `backend/src/main/scala/com/helio/domain/connectors/README.md`

## Added by the merge of origin/main and the last-pass items

- `backend/src/main/scala/com/helio/domain/connectors/GOOGLE-SHEETS.md`
- `backend/src/test/scala/com/helio/domain/connectors/TwitchBrandSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V171TwitchGrantNonSuperuserSpec.scala`
- `openspec/specs/snowflake-connector/spec.md`
- `openspec/specs/connector-brands/spec.md`
- `openspec/specs/connector-registry/spec.md`
- `openspec/changes/archive/2026-12-26-snowflake-source/design.md`
- `openspec/changes/archive/2026-12-26-snowflake-source/first-real-test.md`
- `openspec/changes/archive/2026-12-26-snowflake-source/red-run/last-pass-red.txt`
- `openspec/changes/archive/2026-12-26-snowflake-source/red-run/last-pass-red-cost-note.txt`

## Added when HEL-2288 was combined into the same pull request

- `frontend/src/features/sources/ui/SourceLocationLine.tsx` — the panel's location line, apart so HEL-2288's kind-comparison guard stays strict on the panel
- `frontend/src/features/pipelines/billedKindGuard.test.ts` — exempts that display-only file
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeDeadlineSpec.scala` — the cancel request is well formed (guard; mutation in `red-run/`)
- `backend/src/test/scala/com/helio/domain/connectors/SnowflakeStub.scala` — records each request's line and content type
- `frontend/src/features/sources/ui/forms/SnowflakeForm.tsx` — cost note says when a read now happens
- `frontend/src/features/sources/ui/forms/SnowflakeForm.test.tsx` — the same
- `openspec/specs/snowflake-connector/spec.md` — cost requirement
- `docs/snowflake-sources.md` — what costs credits
- `docs/feature-flags.md` — launch condition met by this change
- `openspec/changes/archive/2026-12-26-snowflake-source/first-real-test.md` — launch condition and one cost check
- `openspec/changes/archive/2026-12-26-snowflake-source/red-run/mutation-cancel-content-type.txt`
- `openspec/changes/archive/2026-12-26-snowflake-source/red-run/mutation-shared-price-ci-specs.txt` — the shared per-field price lowered: the always-run margin spec is red
- `openspec/changes/archive/2026-12-26-snowflake-source/red-run/mutation-shared-price-heap-measured.txt` — the same fault: `BigQueryReadHeapSpec` with `HELIO_MEASURE=1` is red
- `openspec/changes/archive/2026-12-26-snowflake-source/evaluation-3.md`
- `openspec/changes/archive/2026-12-26-snowflake-source/changed-files.md`
