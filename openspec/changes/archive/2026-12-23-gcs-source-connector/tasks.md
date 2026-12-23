## Standing Constraints

- [C1] Migration V168 (reserved) only widens data_sources_source_type_check to add 'gcs', keeping every existing value; tested against the real migration chain; number re-checked on origin/main before merge. No other migration.
- [C2] Formats beyond CSV ship only if ObjectFormatParser needs no new code; say which formats shipped.
- [C3] OWNER: user's own service-account key only; never ADC, default credential chain, or the uploads backend's credentials; proven by a test with ambient credentials present showing the read is refused.
- [C4] OWNER: feature flag gcsSource, off for every tier, gating tile, create, config edit and every read like googleSheets.
- [C5] OWNER: brand mark only where Google's published guidelines allow and it is confirmed; record the check; else generic icon; use the existing brand registry.

## 1. Red first

- [x] 1.1 Write the failing specs of section 4 (backend) and 5 (frontend) first; commit the raw red run as .txt before implementation code

## 2. Backend

- [x] 2.1 V168 migration (design Migration Plan); verify Flyway chain applies on the lane DB and a gcs row inserts
- [x] 2.2 `ConnectorTransport.ObjectStorage`, `GcsSourceConfig`, `GcsSource`, `DataSourceKind.Gcs`, `GcsConnectorDriver.metadata` in `ConnectorRegistry`; verify ConnectorRegistrySpec/DataSourceSpec
- [x] 2.3 Extract `GoogleServiceAccountToken(scope)` from BigQuery (D4); verify all BigQuery specs pass unchanged
- [x] 2.4 `GuardedObjectFetch` (D3): guarded, pinned, headers, toStrict cap; verify its spec (cap declared + streamed, 3xx, non-2xx unread)
- [x] 2.5 `ObjectStoreClient` + `ObjectStorageRead` (D2) and the GCS client (D3 URLs, key encoding, generation pin); verify reader spec order
- [x] 2.6 `GcsConnectorDriver`: key load, owner flag gate, 15 s total deadline with D6 (a)-(c) permit semantics, rows pool, curated errors (D8); verify driver specs incl. the D6 mutations
- [x] 2.7 Credential plumbing (D5): prefix param, per-kind delete and teardown map; verify delete/teardown specs for both kinds
- [x] 2.8 Payloads, codec, protocol arms, response redaction, schema `data-source.schema.json`; verify schema drift check and redaction spec
- [x] 2.9 Service ops in their own trait (`SourceGcsOps`): create/infer/test/refresh/preview with flag first; config edit flag then refusal; verify route specs
- [x] 2.10 Engine loader, pre-read claim, rowCap, cost estimator, sample isLive, rename/projection arms, error messages listing kinds; verify run spec
- [x] 2.11 `FeatureFlags.GcsSource`, off message, `AuthRefusal.GcsSourceOff`, `isLimitError`; brand entry (D10) with `feature`; wiring in ApiRoutes*; verify flag specs
- [x] 2.12 Readiness (D7): `gcsSource` on `CONNECTOR_MASTER_KEY`/`_ID` in FeatureFlagWiring; verify FeatureFlagWiringSpec case
- [x] 2.13 Contracts (D13): brand-response schema `object_storage`, brands.json-vs-schema test, registry header comment; verify the new test

## 3. Frontend

- [x] 3.1 Types (`gcsSourceConfig.ts`), `dataSource.ts` union kept under 400 lines (split here); verify typecheck
- [x] 3.2 Service + thunks in own files; `SOURCES_ROUTE_KINDS`, `TestConnectionAffordance`; verify jest
- [x] 3.3 `GcsSourceForm` + `BRAND_FORMS.gcs` with `feature: "gcsSource"`; `cloud` icon key; verify form tests
- [x] 3.4 `labelForKind`, `SourceListTable` (`gs://` location), `SourceDetailPanel`, toasts; fixtures `brands.json`, `brands-off.json`, `me-*.json`; verify pinned-fixture tests

## 4. Backend tests

- [x] 4.1 No-ADC proof (D4 a: loopback stub as token endpoint + metadata host, zero requests, `iss` = user key; b: scan guard), each mutation shown red
- [x] 4.2 Read-only: only GETs recorded across create, preview, refresh, run
- [x] 4.3 Size: oversized metadata refused with no media request; streamed overrun refused at cap
- [x] 4.4 Errors: 404, 403, token failure, timeout (create answers the envelope inside 20 s), non-numeric size, parse failure give curated 4xx / fetchError, no key or token text
- [x] 4.5 Redaction red-first on create, get, list, MCP-relayed responses; key row deleted with the source
- [x] 4.6 Flag off: brand hidden, create/infer/test/config edit 403 FEATURE_OFF, owner-off read refused with zero outbound
- [x] 4.7 Uploads unaffected: GcsFileSystemSpec and LocalFileSystem specs pass with no edits to them or `infrastructure/storage`
- [x] 4.8 Formats: CSV end to end; JSON/NDJSON/Parquet through the same path if C2 holds

## 5. Frontend and e2e tests

- [x] 5.1 Jest: form validation, flag-off tile hidden, flag-on tile shows the form, redacted config renders the email only
- [x] 5.2 e2e (fast, per-test users): tile absent for a free user; owner with `gcsSource=owner` sees the form and a malformed key gets the curated 400

## 6. Docs

- [x] 6.1 Connectors README (transport, seam, GCS notes), helio-api-contract skill, docs/feature-flags.md; verify no file past ~400 lines
