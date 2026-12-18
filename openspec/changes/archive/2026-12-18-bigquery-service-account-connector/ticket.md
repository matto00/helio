# HEL-527: BigQuery connector (service-account auth, dataset/table or query, typed schema)

## Description

The existing generic `sql` connector (`backend/src/main/scala/com/helio/domain/SqlConnector.scala`) is JDBC/DriverManager over postgres/mysql and does not cover BigQuery (service-account auth, no host/port, query-billing semantics). BigQuery is one of the two highest-priority warehouse targets. It reuses the typed-source pattern (subtype in `DataSource.scala`, kind in `DataSourceKind`, create dispatch in `SourceRoutes.scala`, service logic in `SourceService.scala`, projection/redaction in `DataSourceProtocol.scala`) and the Connector SPI (HEL-449).

Premise note (orchestrator, 2026-12-18): the file list above predates HEL-2181. `SqlConnector.scala` is now `domain/connectors/SqlConnectorDriver.scala`; `checkQuery` is now `ReadOnlySqlGuard`/`ReadOnlySqlLexer`; the SPI is `domain/connectors/ConnectorDriver.scala`; per-kind config payloads live in `api/protocols/sources/SourceConfigPayloads.scala`. Follow `backend/src/main/scala/com/helio/domain/connectors/README.md` ("How to add a connector") where it and this ticket disagree. Evidence: `.concertino/runs/HEL-527/evidence/premise-validation.md` (main checkout).

## Scope

* Domain: `BigQuerySource` subtype + `BigQuerySourceConfig(projectId, dataset?, table?, query?, location?)` (either a `SELECT` query or a dataset+table pick); add `"bigquery"` to `DataSourceKind`. No DB migration (kind + JSON config already supported).
* Connector implementing the SPI via the BigQuery client/API using a service-account key; `fetch` runs a read-only query (or `SELECT * FROM dataset.table LIMIT maxRows`); map BigQuery column types to JsValue for the schema-inference facade (HEL-473).
* Read-only enforcement: reject DDL/DML (reuse/extend `SqlConnector.checkQuery`); request read-only BigQuery scope.
* Auth: service-account JSON key is a secret: store + redact via HEL-460; never echo it in a response.
* Routes: `bigquery` create dispatch producing the fetch-error envelope (HEL-468) on failure.
* Row cap + query timeout consistent with `SqlConnector` (`maxRows`, 30s timeout analog).

## Acceptance criteria

* Creating a `bigquery` source with a valid service-account key + query/table reads rows and infers a typed schema (BigQuery types mapped correctly, incl. nullable).
* A DDL/DML query is rejected before execution; only read scope is requested.
* The service-account key never appears in any API response (redaction verified); auth failure yields the fetch-error envelope, not a 500.
* ScalaTest with the BigQuery client mocked (override-hook pattern).
* Backward-compatible; additive kind; `DataSourceKind.parseKind` round-trips.

## Out of scope

* Config UI + MCP tool (dedicated per-dialect UI/MCP is folded into this ticket's frontend/MCP wiring: include a `create_bigquery_data_source` MCP tool and a BigQuery form; but shared large-result paging is HEL-425's streaming ticket).
* Streaming/paging of very large results (separate ticket).

## Dependencies

* Blocked by HEL-449 (SPI) and HEL-460 (secret storage for the service-account key). Uses HEL-468 + HEL-473. Related to HEL-437.

## Carried over from HEL-555 (Nov 24 cleanup)

* BigQuery result paging now belongs to this ticket. HEL-555 (the separate streaming/paging ticket named under Out of scope) was closed because the generic SQL driver already caps rows with setMaxRows and reports truncation. The BigQuery connector should page large results, or at least cap them and report truncation the same way.
