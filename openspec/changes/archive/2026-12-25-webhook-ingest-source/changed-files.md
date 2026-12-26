# Changed files

One full path per bullet (the squash guard does not expand brace shorthand).

## Migration and configuration

- `backend/src/main/resources/db/migration/V170__add_webhook_ingest.sql`
- `backend/src/main/resources/application.conf`

## Ingest endpoint and token

- `backend/src/main/scala/com/helio/api/routes/sources/WebhookIngestRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/WebhookTokenRoutes.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWebhookOps.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceWebhookOps.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestService.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestSettings.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookIngestTokenService.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala`
- `backend/src/main/scala/com/helio/services/ratelimit/IpLimitPolicy.scala`

## Wiring and the arms of the new kind

- `backend/src/main/scala/com/helio/api/ApiRoutes.scala`
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala`
- `backend/src/main/scala/com/helio/api/ApiRoutesTree.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceResponses.scala`
- `backend/src/main/scala/com/helio/api/routes/SchemaShells.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourcePreviewRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/SourceRoutes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorRegistry.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorTransport.scala`
- `backend/src/main/scala/com/helio/domain/connectors/README.md`
- `backend/src/main/scala/com/helio/domain/connectors/RestRootSelector.scala`
- `backend/src/main/scala/com/helio/domain/engine/EnginePreReadOps.scala`
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala`
- `backend/src/main/scala/com/helio/domain/features/FeatureFlags.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSourceColumns.scala`
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala`
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetPreviewSourceProjection.scala`
- `backend/src/main/scala/com/helio/services/sources/DataSourceRefreshOps.scala`
- `backend/src/main/scala/com/helio/services/sources/DataSourceService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceRefreshPreviewOps.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala`

## Auto-run arming (D7a)

- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/DebounceDeliveryOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/DeliverySpacing.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineAutoRunDebounceRepository.scala`
- `backend/src/main/scala/com/helio/domain/engine/PipelineCostEstimator.scala`
- `backend/src/main/scala/com/helio/services/pipelines/AutoRunTriggerService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineAutoRunDebounceFirer.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineCostInputGathering.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineSchedulerService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/README.md`
- `backend/src/main/scala/com/helio/services/pipelines/WebhookDeliveryArming.scala`

## Password reset and audit labels

- `backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventLabels.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/EmailLinkTokenRepository.scala`
- `backend/src/main/scala/com/helio/services/auth/PasswordResetMessages.scala`
- `backend/src/main/scala/com/helio/services/auth/PasswordResetService.scala`
- `frontend/src/features/audit/ui/actionLabels.ts`
- `frontend/src/features/auth/README.md`
- `frontend/src/features/auth/passwordReset/ResetPasswordPage.tsx`
- `shared-test-fixtures/audit-sort/labels.json`

## Backend tests

- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/EmailVerificationRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/FeatureFlagPayloadConsistencySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/PasswordResetRevocationSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/PasswordResetWebhookSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookAutoRunWiringSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestAtomicitySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestAuthSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestBoundsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestCapacitySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestChunkSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestHeaderLogSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookIngestRlsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookPipelineRunSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookSchemaSeamSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorBrandRegistrySpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorRegistrySpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/RlsPolicyGuardSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V170WebhookIngestNonSuperuserSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/auth/PasswordResetGrantsSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/WebhookAutoRunArmSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/WebhookAutoRunPileupSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/WebhookAutoRunStreamSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/WebhookDeliveryArmingSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/StoredSchemaReadSiteSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/WebhookPayloadReaderSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala`
- `backend/src/test/scala/com/helio/testsupport/SimulatedAutoRunInstance.scala`
- `backend/src/test/scala/com/helio/testsupport/TwoUserRlsApiFixture.scala`
- `backend/src/test/scala/com/helio/testsupport/WebhookAutoRunSupport.scala`
- `backend/src/test/scala/com/helio/testsupport/WebhookIngestFixture.scala`

## Frontend sources feature

- `frontend/src/features/connectors/brandIcons.tsx`
- `frontend/src/features/connectors/connectorBrands.test.ts`
- `frontend/src/features/connectors/connectorBrands.ts`
- `frontend/src/features/sources/README.md`
- `frontend/src/features/sources/services/dataSourceServiceWebhook.test.ts`
- `frontend/src/features/sources/services/dataSourceServiceWebhook.ts`
- `frontend/src/features/sources/test/webhookFixtures.ts`
- `frontend/src/features/sources/types/dataSource.ts`
- `frontend/src/features/sources/types/webhookSourceConfig.ts`
- `frontend/src/features/sources/ui/AddSourceModalTypes.ts`
- `frontend/src/features/sources/ui/SourceBrandPicker.test.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.css`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.webhook.test.tsx`
- `frontend/src/features/sources/ui/SourceListTable.tsx`
- `frontend/src/features/sources/ui/brandForms.ts`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.css`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.test.tsx`
- `frontend/src/features/sources/ui/forms/WebhookSourceForm.tsx`
- `frontend/src/features/sources/ui/webhook/CopyButton.tsx`
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.css`
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.test.tsx`
- `frontend/src/features/sources/ui/webhook/WebhookDeliverySection.tsx`
- `frontend/src/features/sources/ui/webhook/WebhookTokenControls.tsx`
- `frontend/src/features/sources/ui/webhook/exampleRequest.ts`
- `frontend/src/features/sources/ui/webhook/useWebhookTokenStatus.ts`
- `frontend/src/features/sources/utils/labelForKind.ts`
- `frontend/src/features/auth/passwordReset/ResetPasswordPage.test.tsx`

## Contracts, fixtures, docs and e2e

- `.claude/skills/helio-api-contract/SKILL.md`
- `.claude/skills/helio-env-vars/SKILL.md`
- `docs/dev-data-teardown.md`
- `docs/feature-flags.md`
- `docs/secrets-inventory.md`
- `docs/user-reference-inventory.md`
- `schemas/sources/connector-brand-response.schema.json`
- `schemas/sources/data-source.schema.json`
- `schemas/sources/webhook-delivery-response.schema.json`
- `schemas/sources/webhook-source-response.schema.json`
- `schemas/sources/webhook-token-created-response.schema.json`
- `schemas/sources/webhook-token-status-response.schema.json`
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
- `e2e/hel604-webhook-source.spec.ts`

## Final review findings and the CI compile job

- `.github/workflows/ci.yml`
- `CONTRIBUTING.md`
- `MISTAKES.md`
- `openspec/specs/webhook-ingest-source/spec.md`
- `backend/src/main/scala/com/helio/domain/connectors/RestRootSelector.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/V170WebhookIngestNonSuperuserSpec.scala`
- `e2e/support/hel2034-add-source-suite.ts`
- `frontend/src/features/sources/hooks/useSourcePreview.ts`
- `backend/src/main/scala/com/helio/services/sources/JsonValueDigest.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRoundTripSpec.scala`
- `backend/src/main/scala/com/helio/services/sources/WebhookNumberHold.scala`
- `backend/src/test/scala/com/helio/services/sources/WebhookEstimateSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/WebhookShapes.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookDensestDeliverySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookRowWidthSpec.scala` — a row too wide for a run is refused at ingest
- `openspec/changes/archive/2026-12-25-webhook-ingest-source/red-run/run12-row-width.txt` — the width spec failing before the check
- `backend/src/main/scala/com/helio/domain/model/StoredJson.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputRepository.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodePayloadHistoryRepository.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotRepository.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputInsightRepository.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertEventRepository.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertRuleRepository.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRowOps.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceAppendOps.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceSchemaOps.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceRequestModels.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/main/scala/com/helio/services/sources/DataSourceRowResults.scala` — long numbers in stored values are read back (`StoredJson`)
- `backend/src/test/scala/com/helio/api/routes/sources/WebhookLongNumberReadSpec.scala` — history, payload, dataset, alert and insight reads after 1e150
- `openspec/changes/archive/2026-12-25-webhook-ingest-source/red-run/run13-long-numbers.txt` — that spec failing before the fix
- `backend/project/test-suite-weights.tsv` — rows for this change's backend specs, so the CI legs pack them by their real cost
