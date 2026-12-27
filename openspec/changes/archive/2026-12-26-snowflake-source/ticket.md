# HEL-542: Snowflake connector (warehouse/role/schema, key-pair or password auth)

## Description

Snowflake is the third warehouse target. Unlike the generic `sql` connector, Snowflake needs account/warehouse/role/schema
context and supports key-pair auth in addition to password. It reuses the typed-source + SPI pattern established by the
BigQuery/live-Postgres connectors.

Priority: Medium. Connectors milestone.

## Scope

* Domain: `SnowflakeSource` subtype + `SnowflakeSourceConfig(account, warehouse, database, schema, role, user, auth: password | key-pair, query)`; add "snowflake" to `DataSourceKind`. No DB migration.
* Connector implementing the SPI via the Snowflake JDBC driver: build the account URL, set warehouse/role/schema session params, run a read-only SELECT, map Snowflake column types to JsValue for the HEL-473 inference facade.
* Auth: support password AND key-pair (private key). Both the password and the private key are secrets: store + redact via HEL-460; never echoed.
* Read-only: `SqlConnector.checkQuery` DDL/DML rejection + JDBC read-only; document least-privilege role.
* Routes + fetch-error envelope (HEL-468); `maxRows` + timeout as in `SqlConnector`.
* Per-dialect MCP tool (`create_snowflake_data_source`) + a Snowflake form.

## Acceptance criteria

* Creating a `snowflake` source with valid account/warehouse/role + password OR key-pair reads rows and infers a typed schema.
* DDL/DML rejected + read-only enforced; only a read role is exercised.
* Password and private key never appear in any API response (redaction verified); auth failure gives the fetch-error envelope, not 500.
* ScalaTest with the Snowflake driver mocked.
* Backward-compatible; additive kind.

## Out of scope

* Large-result streaming (separate ticket).

## Restated scope (driver brief, 2026-12-26)

The ticket was written months ago. The driver's brief changes it as follows; design.md records the decision for each.

* A new feature flag `snowflakeSource`, off for every tier.
* Migration V175 is reserved: the `source_type` check needs `snowflake` (the ticket's "No DB migration" is wrong).
* Checkpoint: the SQL REST API instead of the JDBC driver (so "ScalaTest with the driver mocked" becomes a loopback fake of the API).
* Checkpoint: key pair only. It replaces "password OR key-pair" in the criteria.
* Checkpoint: the automatic editor reads stay, with a cost notice; HEL-2288 must be on main before the flag goes on.
* A key or password must not pass through an agent.
* Snowflake is never called and no real account or key is used: loopback fakes only.
