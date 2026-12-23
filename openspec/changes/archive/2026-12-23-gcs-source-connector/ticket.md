# HEL-564: GCS source connector (bucket + object/prefix, service-account auth)

## Description

Helio already talks to GCS for uploads storage: `GcsFileSystem.scala` (`backend/src/main/scala/com/helio/infrastructure/storage/`) sits behind the `FileSystem` abstraction, selected by `HELIO_UPLOADS_BACKEND=gcs`. That is GCS as a *storage sink*; this ticket is GCS as an *ingest source*: read a data object (CSV/JSON/etc.) from a user-specified bucket + object key as a data source.

Original scope (as filed, before the pipelines/outputs remodel):

* Domain: `GcsSource` subtype + `GcsSourceConfig(bucket, objectKey OR prefix, format?)`; add `"gcs_source"` to `DataSourceKind` (distinct from the uploads-backend concept). No DB migration.
* Connector implementing the SPI: read the object bytes via the GCS client; hand bytes to the format-parse layer (HEL-426 format ticket). For this ticket, single-object CSV is the minimum; JSON/NDJSON/Parquet + globbing are follow-ons.
* Auth: service-account credentials. A per-source service-account key is a secret via HEL-460.
* Routes + fetch-error envelope (HEL-468) on read/parse failure; schema inference via HEL-473.
* Refresh: re-read the configured object (newest-object/prefix modes are the refresh ticket).

## Owner rulings (2026-12-23, binding; replace the auth section above)

* **Auth: the user's own service-account key only.** Helio's own GCS identity (the uploads backend's credentials, ADC) is never used to read a user's bucket. Otherwise any user could read any bucket Helio's account can reach, including Helio's own uploads. No Application Default Credentials, no default credential chain. A code or test path that could fall back to an ambient credential is a defect; prove the read is refused with ambient credentials present.
* **Feature flag `gcsSource`, off for every tier**, the same as Google Sheets (`docs/feature-flags.md`). It gates the tile, create, config edit and every read, and has a readiness check if it needs setup.
* **Branded tile** only where Google's logo guidelines allow it (check and record the published guidelines); otherwise a generic icon. Use the existing brand registry (`ConnectorBrandRegistry`, `GET /api/connector-brands`, `brandForms.ts`).

## Restated scope (premise validation 2026-12-23; driver ruling `proceed-with-restated-scope`)

The premise check (`.concertino/runs/HEL-564/evidence/premise-validation.md`) found the ticket stale in four places, restated here:

* Kind name `gcs` (bare, like `bigquery`), declared in `ConnectorRegistry` on a new `object_storage` transport, shaped so S3 (HEL-568) adds a client, not a rework of the seam.
* One migration is required (the ticket said none): **V168** only widens `data_sources_source_type_check` to add `'gcs'`, keeping every existing value (V167 precedent). Tested against the real migration chain; the number is re-checked on origin/main before merge.
* "Companion DataType" no longer exists (HEL-904): creating a source infers and stores its schema, as BigQuery/REST sources do today.
* Credentials follow the BigQuery (HEL-527) per-source key pattern, not `GcsFileSystem`.
* Single object only. Prefix and newest-object modes stay with the refresh ticket.
* Formats: whatever `ObjectFormatParser` (HEL-578) gives without new parse code (CSV minimum; JSON/NDJSON/Parquet if free). The change states which shipped.

## Acceptance criteria (restated)

1. Creating a `gcs` source for a readable CSV object (with the flag on for the caller) reads it, infers a schema, and stores the source with that schema; its rows are readable through preview, refresh and a pipeline run.
2. Auth uses only the service-account key the user supplied for that source. No ADC, default chain or uploads credentials are ever consulted; a test with ambient credentials present shows a read without a valid user key is refused.
3. A missing object, forbidden read, malformed key or parse failure yields the fetch-error envelope (curated message, 4xx), never a 500 and never a key fragment.
4. Read-only: the connector only issues object reads (metadata + media GET); it never writes to the bucket, and its token scope is read-only.
5. A large object is refused by size before its bytes are read, and read under the existing read limits (size cap, `LargeReadGate` permit, rows pool), never buffered past the cap.
6. The per-source key is stored encrypted (connector credentials under `CONNECTOR_MASTER_KEY`) and redacted in every response that carries the source config, including MCP results; proven red-first.
7. The `gcsSource` flag is off for every tier and gates the brand tile, create, config edit and every read (`403 FEATURE_OFF` / curated run refusal), exactly as `googleSheets` does.
8. A brand tile ships per the brand rules above, with the guidelines check recorded in the change.
9. Tests use a mocked GCS client (no real cloud endpoint is ever called).
10. Backward-compatible and additive; the uploads GCS backend (`HELIO_UPLOADS_BACKEND=gcs`, `GcsFileSystem`) is unaffected, proven by its existing specs passing unchanged.

## Out of scope

* S3 (HEL-568, takes V169 after this).
* Prefix/glob multi-file union and newest-object refresh (own tickets).
* New parse-layer code for formats (HEL-2204 owns parse loose ends).
