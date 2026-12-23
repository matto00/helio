# Files modified (HEL-564, Google Cloud Storage source)

Backend, new (main):
- `backend/src/main/resources/db/migration/V168__add_gcs_source_type.sql` — widens `data_sources_source_type_check` to V167's list plus `gcs`
- `backend/src/main/scala/com/helio/api/protocols/sources/GcsSourcePayloads.scala` — create/infer payloads, validation, codec, redaction
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala` — the driver: owner flag gate, stored key only, 15 s deadline, permit semantics
- `backend/src/main/scala/com/helio/domain/connectors/GcsObjectStoreClient.scala` — JSON-API client (metadata then generation-pinned media, `%2F` key encoding, curated errors)
- `backend/src/main/scala/com/helio/domain/connectors/GoogleServiceAccountToken.scala` — token exchange extracted from BigQuery, shared
- `backend/src/main/scala/com/helio/domain/connectors/GuardedObjectFetch.scala` — egress-guarded, address-pinned, capped GET
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageRead.scala` — provider-neutral read order (format, stat, size refusal, permit, read, parse)
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStoreClient.scala` — the provider seam traits
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/SourceCredentialLinks.scala` — per-kind credential-id map for delete and teardown
- `backend/src/main/scala/com/helio/services/sources/SourceGcsOps.scala` — create/infer/test/refresh/preview, flag first

Backend, modified (main):
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala` — builds the one `GcsConnectorDriver` and passes it to the services
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala` — gcs JSON formats and response arms
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceResponses.scala` — `GcsSourceResponse` with redacted config
- `backend/src/main/scala/com/helio/api/routes/SchemaShells.scala` — gcs arm for the schema shell
- `backend/src/main/scala/com/helio/api/routes/sources/SourcePreviewRoutes.scala` — gcs infer/test dispatch
- `backend/src/main/scala/com/helio/api/routes/sources/SourceRoutes.scala` — gcs create dispatch
- `backend/src/main/scala/com/helio/app/FeatureFlagWiring.scala` — `gcsSource` readiness on the master-key settings
- `backend/src/main/scala/com/helio/domain/connectors/BigQueryConnectorDriver.scala` — delegates token handling to the shared extraction (behaviour unchanged)
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorBrandRegistry.scala` — gcs brand, generic cloud icon, flag-tied
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorRegistry.scala` — gcs kind
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorTransport.scala` — `ObjectStorage` transport
- `backend/src/main/scala/com/helio/domain/connectors/README.md` — transport table, seam, GCS notes, permit and deadline
- `backend/src/main/scala/com/helio/domain/engine/EnginePreReadOps.scala` — gcs root claim
- `backend/src/main/scala/com/helio/domain/engine/EngineSourceLoadOps.scala` — gcs load arm
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala` — `gcs` driver parameter
- `backend/src/main/scala/com/helio/domain/engine/PipelineCostEstimator.scala` — gcs is a remote kind
- `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` — gcs row cap, object-size marker, off-message as a limit error, object claim bytes
- `backend/src/main/scala/com/helio/domain/features/FeatureFlags.scala` — `GcsSource` flag (off for every tier) and its off message
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala` — `GcsSource`, `DataSourceKind.Gcs`
- `backend/src/main/scala/com/helio/domain/model/SourceConfigs.scala` — `GcsSourceConfig`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala` — gcs decode/encode
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteOps.scala` — per-kind credential delete, kind-parametrised same-transaction insert
- `backend/src/main/scala/com/helio/infrastructure/persistence/workspace/WorkspaceTeardownRepository.scala` — teardown deletes every kind's credential via the link map
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala` — `GcsSourceOff` FEATURE_OFF refusal
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetPreviewSourceProjection.scala` — rename arm
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` — passes `gcs` to the engine
- `backend/src/main/scala/com/helio/services/sources/DataSourceService.scala` — rename arm
- `backend/src/main/scala/com/helio/services/sources/SourceConfigEditService.scala` — gcs config edit: flag, then "create a new source"
- `backend/src/main/scala/com/helio/services/sources/SourceRefreshPreviewOps.scala` — gcs refresh/preview arms
- `backend/src/main/scala/com/helio/services/sources/SourceSampleService.scala` — gcs is live; engine driver
- `backend/src/main/scala/com/helio/services/sources/SourceService.scala` — `gcs` parameter, mixes in `SourceGcsOps`

Backend tests:
- `backend/src/test/scala/com/helio/domain/connectors/GcsStub.scala` — loopback Cloud Storage stub
- `backend/src/test/scala/com/helio/domain/connectors/GcsConnectorDriverSpec.scala` — driver behaviour, limits, errors, permit semantics
- `backend/src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala` — ambient credentials present, never used; source scan
- `backend/src/test/scala/com/helio/domain/connectors/GcsRegistrationSpec.scala` — registry, brand, flag, readiness, schema validation
- `backend/src/test/scala/com/helio/domain/connectors/GuardedObjectFetchSpec.scala` — guarded fetch
- `backend/src/test/scala/com/helio/domain/connectors/ObjectStorageReadSpec.scala` — read order over a fake client
- `backend/src/test/scala/com/helio/domain/engine/ObjectTooLargeMarkerSpec.scala` — pins the limit marker to the format message
- `backend/src/test/scala/com/helio/services/sources/GcsSourceServiceSpec.scala` — real Postgres and Flyway: create, redaction, flag, delete, V168
- `backend/src/test/scala/com/helio/testsupport/FeatureFlagTestSupport.scala` — Sheets resolvers also turn `gcsSource` on; gcs on/off gates
- `backend/src/test/scala/com/helio/api/routes/auth/FeatureFlagPayloadConsistencySpec.scala` — features now carry `gcsSource`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/FeatureFlagSheetsRoutesSpec.scala` — features now carry `gcsSource`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorRoutesSpec.scala` — nine kinds, gcs transport
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorBrandRegistrySpec.scala` — nine generic brands
- `backend/src/test/scala/com/helio/domain/connectors/ConnectorRegistrySpec.scala` — nine kinds

Frontend:
- `frontend/src/features/connectors/brandIcons.tsx` — `cloud` icon key
- `frontend/src/features/connectors/connectorBrands.ts` — `object_storage` transport; fallback list omits gcs
- `frontend/src/features/connectors/connectorBrands.test.ts` — hidden-by-flag brands now gcs and sheets
- `frontend/src/features/sources/services/dataSourceService.ts` — re-exports gcs requests; refresh route kind
- `frontend/src/features/sources/services/dataSourceServiceCreate.ts` — test-connection type union
- `frontend/src/features/sources/services/dataSourceServiceGcs.ts` — create and infer requests
- `frontend/src/features/sources/types/dataSource.ts` — `gcs` kind and `GcsSource`; REST/SQL configs split out (399 to 370 lines)
- `frontend/src/features/sources/types/gcsSourceConfig.ts` — config and request-body types
- `frontend/src/features/sources/types/restSqlSourceConfig.ts` — REST/SQL config types moved from `dataSource.ts`, re-exported there
- `frontend/src/features/sources/ui/AddSourceModal.tsx` — brand-specific name placeholder
- `frontend/src/features/sources/ui/AddSourceModalTypes.ts` — `gcs` source type
- `frontend/src/features/sources/ui/SourceBrandPicker.test.tsx` — ten tiles with the flag on
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — kind label
- `frontend/src/features/sources/ui/SourceListTable.tsx` — `gs://bucket/key` location
- `frontend/src/features/sources/ui/brandForms.ts` — `BRAND_FORMS.gcs` behind `gcsSource`
- `frontend/src/features/sources/ui/forms/GcsSourceForm.css` — form layout
- `frontend/src/features/sources/ui/forms/GcsSourceForm.test.tsx` — form and flag-gate tests
- `frontend/src/features/sources/ui/forms/GcsSourceForm.tsx` — the form; key cleared after every save
- `frontend/src/features/sources/utils/labelForKind.ts` — kind label

Cycle 2 (evaluation-1.md), changes on top of the lists above:
- `backend/src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala` — rewritten: real key-load path over embedded Postgres, positive control, wider scan
- `backend/src/test/scala/com/helio/domain/connectors/GcsConnectorDriverSpec.scala` — Parquet end to end through the driver
- `backend/src/test/scala/com/helio/services/sources/GcsSourceServiceSpec.scala` — run-path specs (read, flag-off refusal), zero-request asserts, real bigquery key-row test
- `backend/src/main/scala/com/helio/domain/connectors/ObjectStorageRead.scala` — `parquetChild` settings seam (default unchanged)
- `backend/src/main/scala/com/helio/domain/connectors/GcsConnectorDriver.scala` — `parquetChild` hook passed to the read
- `backend/src/main/scala/com/helio/domain/connectors/GcsObjectStoreClient.scala` — Scala `StringBuilder` instead of an inline `java.lang` name
- `backend/src/main/scala/com/helio/domain/connectors/GuardedObjectFetch.scala` — header comment now says the non-2xx body is drained and discarded
- `frontend/src/features/sources/ui/forms/GcsSourceForm.tsx` — role=alert refusal with focus, Test connection, format select, looser bucket check
- `frontend/src/features/sources/ui/forms/GcsSourceForm.test.tsx` — alert/focus, Test connection and format-select cases
- `frontend/src/features/sources/ui/TestConnectionAffordance.tsx` — accepts type `gcs`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` — shows `gs://` location and the key's email for a gcs source
- `frontend/src/features/sources/ui/SourceDetailPanel.test.tsx` — a redacted stored gcs source renders the email and no key field
- `openspec/changes/gcs-source-connector/red-run/d4a-adc-mutation-in-loadkey.txt` — verbatim red run of the ADC-fallback mutation inside the real key-load path
- `openspec/changes/gcs-source-connector/red-run/d4a-green-after-revert.txt` — the same spec green after the mutation is reverted
- `openspec/changes/gcs-source-connector/evaluation-1.md` — the cycle-1 evaluator report

Contracts, fixtures, docs, scripts, e2e:
- `schemas/sources/connector-brand-response.schema.json` — `object_storage` transport
- `schemas/sources/data-source.schema.json` — `GcsSourceResponse`
- `shared-test-fixtures/connector-brands/brands.json` — gcs brand entry
- `shared-test-fixtures/feature-flags/me-all-free.json` — `gcsSource` in features
- `shared-test-fixtures/feature-flags/me-all-owner.json` — `gcsSource` in features
- `shared-test-fixtures/feature-flags/me-off-free.json` — `gcsSource` in features
- `shared-test-fixtures/feature-flags/me-off-owner.json` — `gcsSource` in features
- `shared-test-fixtures/feature-flags/me-ownerOnly-free.json` — `gcsSource` in features
- `shared-test-fixtures/feature-flags/me-ownerOnly-owner.json` — `gcsSource` in features
- `.claude/skills/helio-api-contract/SKILL.md` — the gcs source endpoints, flag and limits
- `.claude/skills/helio-env-vars/SKILL.md` — `HELIO_FEATURE_FLAGS` row: gcsSource readiness and e2e value
- `docs/feature-flags.md` — the `gcsSource` section
- `scripts/e2e-backend.sh` — e2e backend turns `gcsSource` on for the owner tier
- `e2e/hel2216-feature-flag-sheets-tile.spec.ts` — `/me` features now carry `gcsSource`
- `e2e/hel564-gcs-source.spec.ts` — tile absent for free, form and curated key refusal for owner

## Cycle 3 (file-length split)

- `schemas/sources/data-source.schema.json` — the gcs, bigquery and sql branches moved out (468 to 362 lines); the union `$ref`s them by sibling file name.
- `schemas/sources/gcs-source-response.schema.json`, `schemas/sources/bigquery-source-response.schema.json`, `schemas/sources/sql-source-response.schema.json` — the moved branches, wire shape unchanged.
- `scripts/check-schema-drift/case-classes.mjs` — the three branch titles added to the SKIP set (the discriminator `type` is injected on write, so they never matched a case class; they were unchecked inside the skipped DataSourceResponse).
