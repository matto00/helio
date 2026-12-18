## Why

BigQuery is one of the two highest-priority warehouse targets, and helio cannot read it: the `sql` kind is JDBC
host/port with a password, while BigQuery is a REST API with service-account auth and per-query billing. HEL-2181
gave connectors a brand/transport layering, so BigQuery can now ship as a new kind on the existing `http` transport.

## What Changes

- New source kind `bigquery` (query mode or dataset+table mode), registered in `ConnectorRegistry`, with a new
  auth type `service_account` and a generic-icon brand tile "Google BigQuery" in the Add source picker.
- Service-account JSON key stored encrypted in `connector_credentials`, linked from the source; never returned by any
  API response, MCP tool output or log line.
- Read-only by construction: the read-only SQL guard before any call, then a BigQuery dry run that must report a
  `SELECT` statement; the read-only `cloud-platform.read-only` OAuth scope only, from Google's fixed token endpoint.
- Billing cap: every query is dry-run first and refused above 1 GiB; the real run sets `maximumBytesBilled` = 1 GiB.
  Table mode reads with `tabledata.list` (no query billing).
- Rows capped at the source's row cap with `pageToken` paging, truncation reported like the SQL driver.
- Pipeline runs, refresh, preview, schema inference and connection test all read a BigQuery source.
- Frontend: BigQuery form behind the new tile. MCP: `create_bigquery_data_source` tool.
- Flyway V167 adds `bigquery` to the `data_sources.source_type` CHECK constraint (the ticket's "no migration" is wrong).
- `google-auth-library-oauth2-http` declared as a direct dependency at the version already resolved transitively.

## Capabilities

### New Capabilities
- `bigquery-connector`: creating, reading, guarding and billing-capping a BigQuery source, and its key handling.

### Modified Capabilities
- `connector-registry`: the registry holds eight kinds, including `bigquery`.
- `connector-brands`: eight brands; `bigquery` with auth type `service_account`.

## Non-goals

- Editing a BigQuery source's config or rotating its key in place (delete and recreate); refresh is supported.
- BigQuery as an inline pipeline root, in pipeline proposals or in the assistant's tools.
- A BigQuery logo (plain icon; Google Cloud's brand rules were not verified for this use).
- Streaming beyond the row cap; per-source billing caps; job cancellation on timeout.

## Impact

Backend: `domain/model`, `domain/connectors` (new driver), `api/protocols/sources`, `api/routes/sources`,
`services/sources`, `domain/engine` load and claim paths, persistence codec, V167, `build.sbt`.
Frontend: `features/sources` (form, picker, thunks, kind unions), `features/connectors` (brands, icons).
helio-mcp: new tool + API client. Contracts: `schemas/sources`, `shared-test-fixtures/connector-brands`,
`helio-api-contract` skill, connectors README.
