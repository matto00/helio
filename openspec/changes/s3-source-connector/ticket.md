# HEL-568: S3 source connector (bucket + key/prefix, access-key or role auth)

## Description

Companion to the GCS source connector (HEL-564): read data objects from Amazon S3 (or S3-compatible endpoints) as a
data source. Helio has no S3 integration, so this adds the S3 client and its auth. Reuses the typed-source + connector
SPI pattern, the object-storage seam HEL-564 added (`ObjectStoreClient`, `ObjectStorageRead`, `GuardedObjectFetch`)
and the HEL-578 format-parse layer. Medium priority, project "Helio v0.10 — Data Connectors (Ingestion v2)", parent
epic HEL-426 (Object Storage as a Source).

## Owner rulings (2026-12-23, recorded on the ticket; binding, they replace the original auth section)

- Auth: access key + secret ONLY. No instance/role auth, no AWS default credential provider chain, no reuse of the
  uploads backend's credentials, no Application Default Credentials. Helio's own cloud identity is never used to read
  a user's bucket. Any test or code path that could fall back to an ambient credential is a defect: prove it cannot,
  with ambient credentials present, by showing the read is refused.
- Keep the endpoint override for S3-compatible stores (MinIO, R2). Role assumption (IAM role ARN + external ID) is a
  possible later ticket, not this one.
- Feature flag `s3Source`, OFF for every tier (FeatureFlags.scala; docs/feature-flags.md). The flag gates the tile,
  create, config edit and every read, exactly as googleSheets/gcsSource do, with a readiness check for its setup.
- Branded tile only where the brand's published rules allow; otherwise a plain generic icon. Record what was checked.
  Follow the existing brand registry (ConnectorBrandRegistry, GET /api/connector-brands, brandForms.ts).

## Original scope (as filed) and its restatement against today's tree

- "`S3Source` subtype + `S3SourceConfig(bucket, key OR prefix, region, endpoint?, format?)`; add `s3_source` to
  `DataSourceKind`. No DB migration." -> `S3Source` + `S3SourceConfig(bucket, objectKey, region, endpoint?, format?,
  rowCap)`, kind `s3` (bare, like `gcs`/`bigquery`). A migration IS needed: V169 widens
  `data_sources_source_type_check` (V168's list plus `'s3'`). Prefix mode is deferred, single object here (as GCS
  shipped), to the two existing HEL-426 children that name S3 explicitly: HEL-583 (glob/prefix multi-file union;
  scope "Extend `GcsSourceConfig`/`S3SourceConfig` to accept a `prefix` or glob pattern") and HEL-587 (newest object
  under a prefix; criterion "consistent for GCS and S3"). Both are Backlog and were read 2026-12-23; both still say
  "companion DataType" in places (stale since HEL-904). Reported to the driver before Execution.
- "Connector via the AWS S3 SDK, access-key AND instance/role auth" -> access key + secret only (owner), over the
  HEL-564 seam with a SigV4-signed request through the egress guard, not the SDK (see design.md D3).
- "Store + redact via HEL-460; fetch-error envelope HEL-468; schema inference HEL-473" -> unchanged intent, today's
  names: connector_credentials (CONNECTOR_MASTER_KEY), HasSecrets/SecretRedaction, CreateSourceEnvelope /
  SourceReadRefusal, SchemaInferenceEngine via ObjectStorageRead.

## Acceptance criteria (restated)

1. Creating an `s3` source for a readable CSV object, with the user's access key + secret, reads it, infers a
   schema, and creates the source with that schema (the "companion DataType" no longer exists, HEL-904).
2. Read-only: the connector issues only GET/HEAD requests and never writes to the bucket.
3. The access key id and secret never appear in any API response (create, get, list, config, preview, MCP read
   relay), verified red-first; missing object / forbidden / bad key -> the fetch-error envelope (curated 4xx), not 500.
4. Works against an S3-compatible endpoint override (path-style; MinIO/R2 shape), proven against a local stub.
5. A source with no stored keys, or undecryptable/malformed keys, is refused with ambient AWS credentials present
   (env vars, shared credentials file, metadata endpoint), and no request is made with any ambient credential.
6. Behind `s3Source` (off for every tier): tile, create/infer/test, config edit and every read gated.
7. ScalaTest with the S3 side stubbed (no real cloud endpoint is ever called).
8. Backward-compatible, additive kind; every existing CHECK value kept.

## Out of scope

- GCS (HEL-564, shipped). JSON/NDJSON/Parquet beyond what the shared parse layer gives for free (design D9),
  glob multi-file union, newest-object/prefix refresh (own tickets). Role/IRSA/STS auth. Any write call.

## Dependencies

HEL-449 (SPI), HEL-460 (secret storage), HEL-468, HEL-473, HEL-564 (seam) — all on main.
