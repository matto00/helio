## Why

Helio reads Postgres, MySQL and BigQuery, but not Snowflake, the most common remaining warehouse. The ticket's plan (JDBC
driver, password sign-in, no migration) is out of date; design.md records what replaces it and why.

## What Changes

- A new source kind `snowflake` on the `http` transport: account, user, private key, warehouse, role, optional database
  and schema, and one read-only query.
- Reads go through Snowflake's SQL REST API with Helio's own guarded HTTP client. No new dependency.
- Sign-in by RSA key pair. The key is stored encrypted, never returned, and never sent to Snowflake.
- Read-only in layers: a Snowflake mode of the SQL guard, then a server-side check (`EXPLAIN` of the query as a subquery)
  before the query runs.
- A query is cancelled on Snowflake when Helio stops waiting for it.
- The form and the docs say what costs Snowflake credits, automatic editor reads included. A connection test starts no
  warehouse.
- A feature flag `snowflakeSource`, off for every tier, on the tile, create, infer, test, config edit and every read.
- Migration V175 adds `snowflake` to the `source_type` check.

## Capabilities

### New Capabilities
- `snowflake-connector`: the kind, its sign-in, read-only rules, reads, limits, cost notes, flag and form.

### Modified Capabilities
- `connector-registry`: one more kind, its transport and its auth kind.
- `connector-brands`: one more generic brand behind a flag, and the `key_pair` auth type.

## Impact

Backend connectors, sources services, protocols and routes; one migration; frontend source form and brand list; schemas;
docs. No MCP tool is added.

## Non-goals

- Password, programmatic access token, OAuth or workload identity sign-in.
- An MCP create tool, editing a Snowflake source's config, incremental sync, private connectivity, China-region accounts.
- Reading staged files.
