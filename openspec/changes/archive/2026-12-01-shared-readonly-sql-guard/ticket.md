# HEL-547: Shared read-only SQL enforcement + connection test across warehouse dialects

## Description

Read-only safety for SQL sources today is a single regex in `SqlConnector.checkQuery` (`backend/src/main/scala/com/helio/domain/SqlConnector.scala`) rejecting `CREATE|DROP|ALTER|DELETE|INSERT|UPDATE|TRUNCATE`. Across BigQuery/Postgres/Snowflake this needs to be a shared, dialect-aware guard (e.g. `MERGE`, `COPY`, `GRANT`, multi-statement `;` splitting, comment-hiding) plus a uniform connection-test surface, so every warehouse connector enforces the same posture rather than each re-deriving it.

## Scope

* Promote `checkQuery` into a shared, dialect-aware read-only guard module used by the generic `sql` connector AND the new BigQuery/Postgres/Snowflake connectors: reject additional write/DDL keywords, block stacked statements (`;`-separated), and strip comments before keyword scanning to prevent trivial evasion.
* Uniform `testConnection` implementation contract for the SQL-family connectors (a cheap `SELECT 1`-style probe) feeding the HEL-480 connection-test endpoint.
* Keep the existing behavior a strict superset: everything rejected today stays rejected; message text stays curated (HEL-311 hygiene).

## Acceptance criteria

* The shared guard rejects the current keyword set PLUS stacked statements and comment-hidden DDL/DML; a read-only `SELECT` (incl. CTEs) is allowed.
* All SQL-family connectors (`sql`, `postgres`, `bigquery`, `snowflake`) route through the shared guard — one place to reason about read-only safety.
* `testConnection` for each SQL-family connector returns a normalized ok/error via the guard + a `SELECT 1` probe; no credential in the error.
* Unit tests covering evasion attempts (comments, stacked statements, mixed case).
* Backward-compatible: no previously-accepted read-only query is newly rejected.

## Out of scope

* The BigQuery/Postgres/Snowflake connectors themselves (own tickets — they adopt this guard).
* Non-SQL connectors.

## Dependencies

* Blocked by HEL-449 (SPI) — Done. Feeds HEL-480 (connection-test endpoint) — Done. Adopted by HEL-425 dialect connectors.

## Restated scope (Planning, 2026-12-01 — premise validation)

Recorded per the driver's brief; this restatement only drops connectors that do not exist, so it is not a product call.

* The file moved: the guard is `SqlConnectorDriver.checkQuery` in
  `backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala` (same regex, same message).
* There is no `postgres`, `bigquery` or `snowflake` connector kind. HEL-534 was rescoped 2026-11-24 (the generic `sql`
  driver covers postgresql and mysql); BigQuery/Snowflake are unbuilt. The only SQL-family connector is the `sql`
  driver, dialects `postgresql` and `mysql`. AC bullet 2 is restated as: every path that accepts or runs a `sql`
  source query routes through the one shared guard, and the guard and the probe are standalone, dialect-parameterised
  modules a future dialect connector adopts without re-deriving them.
* AC bullet 3 is restated as: `SqlConnectorDriver.testConnection` (the only SQL-family `testConnection`) runs the
  shared guard on the configured query, then a `SELECT 1` probe, and returns a normalized ok/error with no credential.
* Hard AC from the driver brief: prove backward compatibility with a read-only corpus the old guard accepts and the
  new guard still accepts, and an evasion corpus the new guard rejects; red first, mutation-proven; messages curated.
