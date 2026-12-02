# HEL-534: Live Postgres connector (connection pooling, read-only role guidance)

## Description

Rescoped Nov 24 (cleanup sweep) and narrowed by the driver brief of 2026-12-02. The generic `sql` driver already supports postgresql (`backend/src/main/scala/com/helio/domain/connectors/SqlConnectorDriver.scala`), so the separate `postgres` kind, MCP tool and form are dropped. HEL-547 (merged 7b07fac3d) already delivered the read-only piece: every guarded query runs in a server-enforced read-only transaction with autocommit off and a rollback (`SqlReadOnlyTxn`, `SqlDriverSendCheck`), plus the lexer guard (`ReadOnlySqlGuard`).

What remains is hardening the existing postgresql path:

1. Pooled connections reused across fetch/refresh (instead of a fresh `DriverManager.getConnection` per query), keeping the per-connect `EgressConnectGuard` check.
2. A least-privilege role guide for SQL sources.

Today `SqlConnectorDriver.connect` opens a fresh connection per query and `execute`/`SqlConnectionProbe.test` close it in `finally` — fine for a one-off, wasteful for a live warehouse polled on refresh and on every pipeline run. Users also get no guidance on what database role to give Helio.

## Acceptance criteria

### 1. Pooling (postgresql path)

- Verify current behaviour first (read `SqlConnectorDriver` as it is after HEL-547).
- A pooled source reuses connections across refreshes — proven by test/observation, not by reading config.
- The pool is keyed so two sources / two credentials never share a connection.
- A pooled connection re-enters the HEL-547 read-only transaction setup on EVERY borrow; no state leaks between queries (read-only flag, autocommit, session variables, temp objects, locks); a borrowed connection left mid-transaction is rolled back.
- The egress guard still runs for every NEW physical connection, and the design says why reuse does not bypass it (DNS rebinding: a pooled connection to an address checked earlier).
- Pools are bounded (size, idle timeout, max lifetime), closed when a source is deleted or its config/credentials change, and bounded in count overall (no per-source pool leak).
- If pooling cannot be made safe with the HEL-547 guarantees intact, escalate with options and a recommendation rather than weakening them.

### 2. Least-privilege role guide

- Document the least-privilege role for SQL sources, in docs agents and users read (README/docs and the SQL source form help text):
  - PostgreSQL: no superuser, no `pg_write_server_files`, no `pg_execute_server_program` (nor `pg_read_server_files`), SELECT-only grants, no `lo_export` / `dblink` exposure.
  - MariaDB/MySQL: no FILE privilege, `secure_file_priv` set, no EXECUTE on stored procedures that write (HEL-1943 tracks the CALL gap), SELECT-only.
- Name the residual risks HEL-547's PR (#1333) disclosed: mysql `CALL` of a procedure with its own transaction control can still write (HEL-1943); MySQL < 5.6.5 / engines without read-only transactions now refuse every query; pg `COPY ... TO file` and mysql `SELECT ... INTO OUTFILE` are stopped by the lexer only; file-writing / remote-exec functions inside a SELECT (`lo_export`, adminpack `pg_file_write`, `dblink_exec`) are stopped by no layer — roles are the mitigation.

### Evidence

- Red first (commit as .txt, or keep as evidence and say so in the PR if the hook refuses), plus mutations (e.g. a pool that skips the read-only setup on borrow, a pool shared across credentials).
- Verify on live throwaway pg (and MariaDB where a role-guide claim depends on it) servers with no TCP (unix sockets in scratch), as HEL-547 did; stop each by exact PID. No migration expected.

## Out of scope

- A new `postgres` data-source kind, MCP tool, or form (dropped by the rescope).
- Snowflake / BigQuery; large-result streaming.
- MCP deploy (owner's).
