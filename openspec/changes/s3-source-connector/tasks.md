## Standing Constraints

- [C1] Migration V169 (reserved) only widens data_sources_source_type_check to add 's3', keeping every V168 value; tested on the real chain; number re-checked on origin/main before merge. No other migration.
- [C2] Formats beyond CSV ship only if ObjectFormatParser needs no new code; say which formats shipped.
- [C3] OWNER: the user's own access key + secret only; never env vars, shared files, metadata/instance/role creds, a default chain, ADC, or the uploads backend; proven with ambient credentials present (design D8), each mutation red.
- [C4] OWNER: feature flag s3Source, off for every tier, gating tile, create, config edit and every read like gcsSource; readiness on the connector master key.
- [C5] OWNER: generic icon (AWS guidelines need written permission; brand-check.md); plain-text label "Amazon S3"; existing brand registry only.
- [C6] Reuse the HEL-564 seam: ObjectStoreClient.scala and ObjectStorageRead.scala unedited; GcsConnectorDriver code S3 needs is extracted, not copied, with GCS specs unedited except ONE additive entry (the helper joins GcsNoAmbientCredentialsSpec's scanned file list) and the one literal V169 makes false (GcsSourceServiceSpec's V168 rejected-kind example was 's3') and, by a driver ruling of 2026-12-23 (coordinator session, not the owner), the one GcsConnectorDriverSpec test "D6 a" that asserted the behaviour D3a removes (a stalled media request kept the permit past the deadline); no AWS SDK.
- [C7] No real cloud endpoint is ever called: loopback stubs and mocked clients only.
- [C8] Signing is proven end to end by a signature-verifying stub that recomputes SigV4 from the raw request target and Host; each ambient-credential leg (env, shared file, metadata) has its own mutation shown red.
- [C9] One deadline covers connect, headers and body of every GuardedObjectFetch request (get and head); when it passes the caller gets the typed failure, the large-read permit is free, and the server sees the connection close (design D3a), red first against a real loopback socket server.

## 1. Red first

- [x] 1.1 Write the failing specs of sections 4 and 5 first; commit the raw red run as .txt before implementation code

## 2. Backend

- [x] 2.1 V169 migration (Migration Plan); verify the Flyway chain applies on the lane DB and an s3 row inserts
- [x] 2.2 `ConnectorAuthType.AccessKey`, `S3SourceConfig`, `S3Source`, `DataSourceKind.S3`, `S3ConnectorDriver.metadata` in `ConnectorRegistry`
- [x] 2.3 `AwsSigV4` signer (D4): signed-header list as input, raw byte-exact `Authorization`, redacted toStrings
- [x] 2.4 `GuardedObjectFetch.head` (D3): `declaredSize` only from `HttpEntity.Default`, raw-target support; existing spec unedited and green
- [x] 2.5 `S3ObjectStoreClient` (D5, D7): URL builder, lowercased host, signed Host = sent Host, `Raw-Request-URI` on BOTH head and get, HEAD stat, If-Match GET, curated failures
- [x] 2.6 Shared object-storage driver helper extracted from GcsConnectorDriver (D2), GCS specs unedited but for the one C6 scan-list entry and the V168 negative-kind literal (see files-modified.md); `S3ConnectorDriver` on it with owner gate
- [x] 2.7 Credentials (D6): `S3AccessKey.parse`, `s3` prefix, `SourceCredentialLinks` entry, delete and teardown
- [x] 2.8 Payloads, codec, protocol arms, response redaction (`hasAccessKey`), schemas (D14)
- [x] 2.9 `SourceS3Ops` (create/infer/test/refresh/preview, flag first), config-edit refusal, route wiring; SourceService gets a field + mixin only
- [x] 2.10 Every kind arm next to `gcs` (D10, proofs.md P5 list plus a fresh `git grep` of gcs hits)
- [x] 2.11 `FeatureFlags.S3Source`, off message, `AuthRefusal.S3SourceOff`, `isLimitError`, readiness, brand entry, exact flag-map consumers (D9, D12, P5)
- [x] 2.12 D3a: one aborting deadline over connect, headers and body in `GuardedObjectFetch.get` and `head`; `S3ObjectStoreClient` passes its remaining time to both

## 3. Frontend

- [x] 3.1 `s3SourceConfig.ts`, auth/kind unions, `dataSource.ts` under 400 lines
- [x] 3.2 `dataSourceServiceS3.ts`, `SOURCES_ROUTE_KINDS`, `TestConnectionAffordance` (no thunks file: the form calls the service directly, as the GCS form does)
- [x] 3.3 `S3SourceForm` + `BRAND_FORMS.s3` (`feature: "s3Source"`), `hard-drive` icon key
- [x] 3.4 `labelForKind`, `SourceListTable` (`s3://`), `SourceDetailPanel` (split if past ~400), fixtures

## 4. Backend tests

- [x] 4.1 Signer vectors and encoding mutations (proofs.md P1); wire target = signed target via the verifying stub (P2)
- [x] 4.2 Ambient-credential proof, one red mutation per leg, explicit-list scan (P3)
- [x] 4.3 Secret-leak proof at DEBUG across failures, Lefts and toStrings (P4)
- [x] 4.4 Read-only: only HEAD and GET recorded across create, preview, refresh, run; endpoint override path-style; URL builder unit cases
- [x] 4.5 Size: Content-Length absent / 0 / non-numeric / over cap refused with no GET; streamed overrun at cap; 412 refused
- [x] 4.6 Errors: 404, 403, 3xx, blocked, timeout (envelope inside 20 s), missing ETag, dot-segment key, parse failure; no key or signature text
- [x] 4.7 Redaction red-first on create, list (the route MCP reads relay; no get-by-id source route exists), rename and preview responses; missing keys 400; credential row deleted with source
- [x] 4.8 Flag off: brand hidden, create/infer/test/config edit 403 FEATURE_OFF, owner-off read refused with zero outbound; readiness
- [x] 4.9 Formats: CSV end to end; JSON/NDJSON/Parquet through the same path if C2 holds (it held: all four ship, no parse-layer change)
- [x] 4.10 Deadline proof (proofs.md P6), red first: silent server and trickled body, permit free again, connection closed; GCS specs green

## 5. Frontend and e2e tests

- [x] 5.1 Jest: form validation, secret never prefilled, flag-off tile hidden, redacted config renders no key
- [x] 5.2 e2e `hel568-s3-source` (fast, per-test users, no cloud call): tile absent for a free user; owner with `s3Source=owner` sees the form; missing keys get the curated 400; hel2216 exact flag map updated

## 6. Docs

- [x] 6.1 Connectors README, helio-api-contract skill, helio-env-vars if touched, docs/feature-flags.md; no file past ~400 lines
