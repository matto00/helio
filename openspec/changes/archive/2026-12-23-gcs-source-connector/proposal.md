## Why

Users keep data files in their own Google Cloud Storage buckets and cannot read them into Helio without downloading
and re-uploading. HEL-578 built the object-format parse layer for exactly this; nothing calls it yet. This change adds
the first object-storage source, GCS, read with the user's own service-account key (owner ruling 2026-12-23), behind
a feature flag that is off for every tier.

## What Changes

- New source kind `gcs` on a new `object_storage` transport: one bucket + one object, read-only, single object.
- An object-storage seam (`ObjectStoreClient` + a shared reader that applies size cap, read permit and parse) so S3
  (HEL-568) adds a client only.
- Auth: the per-source Google service-account key the user supplies, stored encrypted like BigQuery's
  (`gcs:<sourceId>` credential row). Never ADC, a default credential chain or the uploads backend's credentials.
- Formats: whatever `ObjectFormatParser` gives with no new parse code (CSV minimum; JSON, NDJSON, Parquet if free).
- Feature flag `gcsSource`, off for every tier, gating the tile, create, infer/test, config edit and every read.
- A `gcs` brand tile (generic icon unless Google's guidelines allow a mark; the check is recorded).
- Migration V168: widen `data_sources_source_type_check` to add `'gcs'`, keeping every existing value.
- Frontend form, types, service and thunks; docs (connectors README, API contract skill, feature-flags doc).

## Capabilities

### New Capabilities
- `gcs-source-connector`: the `gcs` source kind, its auth, read path, limits, errors, redaction and flag.

### Modified Capabilities
- `connector-registry`: the registry and `GET /api/connector-types` enumerate `gcs` on `object_storage`.
- `connector-spi`: the transport vocabulary adds `object_storage`.
- `connector-brands`: a ninth kind brand `gcs`, tied to the `gcsSource` flag.

## Non-goals

- S3 (HEL-568, next; takes V169).
- Prefix, glob, multi-object union, newest-object refresh.
- New parse-layer code (HEL-2204).
- An MCP create tool for GCS (MCP read tools still redact the key).
- Writing to a bucket, ever.

## Impact

Backend: `domain/connectors` (new driver, client, seam), `domain/model`, `api/protocols/sources`, `services/sources`,
`infrastructure/persistence/sources` (credential prefix, delete, teardown), engine loader, feature flags, one
migration. Frontend: `features/sources`, `features/connectors`. Schemas: `data-source.schema.json`, `connector-brand-response.schema.json`, brand fixtures,
feature-flag fixtures. No new dependency. `GcsFileSystem` and `HELIO_UPLOADS_BACKEND=gcs` untouched.
