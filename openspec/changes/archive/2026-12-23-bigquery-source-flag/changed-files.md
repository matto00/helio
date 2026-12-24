# Changed files (HEL-2252)

## Backend
- `backend/src/main/scala/com/helio/domain/features/FeatureFlags.scala` - `BigQuerySource` flag and its off message
- `backend/src/main/scala/com/helio/app/FeatureFlagWiring.scala` - readiness; `GcsSetting` renamed `KeyedSourceSetting`
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala` - `BigQuerySourceOff`
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryConnectorDriver.scala` - owner gate in `withReader`, fail closed
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala` - passes the process gate to the driver
- `backend/src/main/scala/com/helio/services/sources/SourceBigQueryOps.scala` - `whenOn` on create, infer and test
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala` - flag check before the create-a-new-source 400
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala` - brand tied to the flag
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` - off message is a limit error
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala` - comment
- `backend/src/main/scala/com/helio/domain/connectors/README.md` - the flag

## Backend tests
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryFlagDriverSpec.scala` - new
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryRegistrationSpec.scala` - new
- `backend/src/test/scala/com/helio/services/sources/BigQueryFlagServiceSpec.scala` - new
- `backend/src/test/scala/com/helio/services/sources/BigQueryFlagRunSpec.scala` - new (manual and scheduled runs)
- `backend/src/test/scala/com/helio/api/routes/sources/BigQueryFlagRoutesSpec.scala` - new (real routes and wiring)
- `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala` - BigQuery resolvers; Sheets resolvers set it too
- `BigQueryStub`, `BigQueryReadSupport`, `BigQueryPagedStub`, `BigQueryConnectorDriverSpec`, `BigQueryReadTotalLimitSpec`, `BigQuerySameHashSpec`, `BigQuerySourceServiceSpec` - set-up only: the flag turned on
- `FeatureFlagSheetsRoutesSpec`, `FeatureFlagPayloadConsistencySpec` - exact new values (D7)

## Frontend, e2e, fixtures, MCP, docs
- `frontend/src/features/sources/ui/brandForms.ts` - `bigquery` entry with a flag and no form; `Form`, `ownsFooter` optional
- `frontend/src/features/sources/ui/AddSourceModal.tsx` - uses a brand form only when the entry has one
- `frontend/src/features/connectors/connectorBrands.ts` - BigQuery out of the fallback list
- `frontend/src/features/sources/ui/bigQuerySourceGate.test.tsx` - new
- `connectorBrands.test.ts`, `AddSourceModal.brands.test.tsx`, `AddSourceModal.rowCapNotice.test.tsx`, `sheetsClientGate.test.tsx`, `GcsSourceForm.test.tsx` - D7
- `shared-test-fixtures/feature-flags/*.json` - one more flag; BigQuery out of the all-off brand list
- `scripts/e2e-backend.sh` - `bigquerySource=owner`
- `e2e/hel527-bigquery-source.spec.ts` - owner-tier users; new free/owner tile and 403 test
- `e2e/hel2225-add-source-row-cap-notice.spec.ts`, `e2e/support/hel2034-add-source-suite.ts` - owner-tier user for the BigQuery steps
- `e2e/hel2216-feature-flag-sheets-tile.spec.ts`, `e2e/hel2181-add-source-brand-tiles.spec.ts` - exact values; header
- `helio-mcp/src/tools/bigQuerySource.ts` - tool description; `bigQuerySource.featureOff.test.ts` - new
- `docs/feature-flags.md`, `.claude/skills/helio-api-contract/SKILL.md`, `.claude/skills/helio-env-vars/SKILL.md` - the flag

## Full paths of the files named by short name above
- `backend/src/test/scala/com/helio/api/routes/auth/FeatureFlagPayloadConsistencySpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryConnectorDriverSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryPagedStub.scala`
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryReadSupport.scala`
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryReadTotalLimitSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/BigQuerySameHashSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/BigQueryStub.scala`
- `backend/src/test/scala/com/helio/services/sources/BigQuerySourceServiceSpec.scala`
- `frontend/src/features/connectors/connectorBrands.test.ts`
- `frontend/src/features/featureFlags/sheetsClientGate.test.tsx`
- `frontend/src/features/sources/ui/AddSourceModal.brands.test.tsx`
- `frontend/src/features/sources/ui/AddSourceModal.rowCapNotice.test.tsx`
- `frontend/src/features/sources/ui/forms/GcsSourceForm.test.tsx`
- `helio-mcp/src/tools/bigQuerySource.featureOff.test.ts`
- `shared-test-fixtures/feature-flags/brands-off.json`
- `shared-test-fixtures/feature-flags/me-all-free.json`
- `shared-test-fixtures/feature-flags/me-all-owner.json`
- `shared-test-fixtures/feature-flags/me-off-free.json`
- `shared-test-fixtures/feature-flags/me-off-owner.json`
- `shared-test-fixtures/feature-flags/me-ownerOnly-free.json`
- `shared-test-fixtures/feature-flags/me-ownerOnly-owner.json`
