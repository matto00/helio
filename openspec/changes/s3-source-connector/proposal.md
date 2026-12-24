## Why

Users keep data in Amazon S3 and S3-compatible stores (MinIO, Cloudflare R2), and Helio cannot read it. HEL-564 built
an object-storage seam for Cloud Storage and said S3 should need only a client; this change adds that client, with
the user's own access key as the only credential Helio ever uses (owner ruling 2026-12-23).

## What Changes

- New source kind `s3`: `S3Source` + `S3SourceConfig(bucket, objectKey, region, endpoint?, format?, rowCap)`, on the
  `object_storage` transport, read through the shared `ObjectStorageRead` (format, size cap, permit, parse).
- `S3ObjectStoreClient`: HEAD + GET with AWS Signature Version 4, signed with the stored access key and secret, sent
  through the egress guard. No AWS SDK, no credential chain: no code path can reach an ambient credential.
- `GuardedObjectFetch` gains an additive HEAD that returns selected response headers (S3 reports size and ETag in
  headers, not a body); its GET is unchanged.
- Keys stored encrypted in one connector credential (CONNECTOR_MASTER_KEY), never echoed in any response.
- Flag `s3Source`, off for every tier, gating the tile, create/infer/test, config edit and every read, with a
  readiness check on the connector master key.
- Brand tile "Amazon S3" with a generic icon (AWS trademark guidelines forbid the logo without written permission;
  brand-check.md).
- Migration V169: widen `data_sources_source_type_check` with `'s3'` (every existing value kept).
- Frontend: S3 source form, list/detail rendering, service + thunks, fixtures.

## Capabilities

### New Capabilities

- `s3-source-connector`: create, test, infer, read and refresh of an `s3` source, its auth, limits, errors and flag.

### Modified Capabilities

- `connector-registry`: the registry lists the `s3` kind on the object-storage transport.
- `connector-brands`: a flagged `s3` brand with a generic icon.

## Impact

Backend connectors, sources services/protocols/routes, persistence credential links, engine read arms, feature flags,
one Flyway migration; frontend sources feature; schemas; e2e flag list and one e2e spec; docs/feature-flags.md and the
API-contract skill. No new dependency.

## Non-goals

Role/instance/STS auth, the AWS SDK, prefix or multi-object reads, newest-object refresh, any write to a bucket, an
MCP create tool, GCS changes beyond the shared fetch's additive HEAD.
