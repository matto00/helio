## Why

The BigQuery source (HEL-527) shipped before feature flags existed, so every user can create one, yet it has never read a
real BigQuery project. The owner ruled (2026-12-23) that it must be behind a flag, off for every tier, before release
v0.10.5, as Google Sheets and Google Cloud Storage already are.

## What Changes

- New flag `bigquerySource` in `FeatureFlags.scala`, off for every tier, with the same readiness settings as `gcsSource`
  (`CONNECTOR_MASTER_KEY`, `CONNECTOR_MASTER_KEY_ID`).
- With the flag off for the caller: no BigQuery tile (server list, client list and client fallback list); create, infer,
  test and config edit answer `403 FEATURE_OFF`.
- With the flag off for a source's owner: every read is refused with a curated message before the key is decrypted or any
  request leaves the server. The source, its stored rows and its Outputs are kept. Rename and delete keep working.
- The e2e backend turns the flag on for the owner tier. The BigQuery e2e specs register an owner-tier user.
- Docs and the API and env-var references describe the flag.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `bigquery-connector`: a new requirement that `bigquerySource` gates every entry point and every read.
- `connector-brands`: the `bigquery` brand is tied to `bigquerySource`, so the all-off list has 7 brands.
- `connector-registry`: the picker shows 7 tiles, BigQuery follows them only while its flag is on, and the fallback list
  holds only brands no flag can hide.

## Impact

- Backend: `FeatureFlags`, `FeatureFlagWiring`, `AuthRefusal`, `ConnectorBrandRegistry`, `BigQueryConnectorDriver`,
  `SourceBigQueryOps`, `SourceConfigEditService`, `SourceReadLimits`, `ApiRoutesPipelineWiring`.
- Frontend: `brandForms.ts`, `AddSourceModal.tsx`, `connectorBrands.ts`.
- helio-mcp: tests only. The tools relay the backend's refusal. No MCP deploy.
- `scripts/e2e-backend.sh`, `shared-test-fixtures/feature-flags/`, docs and skills.
- No migration, no new dependency, no wire change beyond one more key in `features`.

## Non-goals

- Turning the flag on for anyone, or a real-project check (HEL-2200).
- Any change to how BigQuery reads work when the flag is on.
