# Database roles for SQL sources

A Helio SQL source runs one stored `SELECT` query against your database, on refresh, on preview and on every pipeline run.
Give Helio **a dedicated, read-only database role** and nothing more. This page says what that role looks like on PostgreSQL
and on MariaDB/MySQL, how to check it, and what Helio does and does not protect you from.

## Why a role, when Helio already blocks writes

Helio enforces read-only on its own side in layers: a lexical guard on the query text (`ReadOnlySqlGuard`), a check of the text the
driver actually sends, and a server-enforced read-only transaction around every query (`SqlReadOnlyTxn`: the database itself refuses
a write with SQLSTATE `25006`). Saved PostgreSQL sources also reuse pooled connections, reset between reads (see the
`sql-connection-pooling` capability spec, `openspec/specs/sql-connection-pooling/spec.md`).

A database role is the only layer that holds even if one of those has a gap. It is also the only layer that stops what a read-only
transaction cannot: writing files or running programs on the **database server**, and calling functions that reach outside the
database. Treat the role as the last line of defence, not the first.

## PostgreSQL

```sql
-- as a superuser or the database owner
CREATE ROLE helio_reader LOGIN PASSWORD '<a long random password>'
  NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;

GRANT CONNECT ON DATABASE <db> TO helio_reader;
GRANT USAGE ON SCHEMA <schema> TO helio_reader;
GRANT SELECT ON <table>, <table> TO helio_reader;          -- only what the queries read
-- or, for a whole schema, now and for tables created later:
GRANT SELECT ON ALL TABLES IN SCHEMA <schema> TO helio_reader;
ALTER DEFAULT PRIVILEGES IN SCHEMA <schema> GRANT SELECT ON TABLES TO helio_reader;

-- one more layer; a session can undo it, so it does not replace the grants above
ALTER ROLE helio_reader SET default_transaction_read_only = on;
```

Never grant the role:

- `pg_write_server_files`, `pg_read_server_files` or `pg_execute_server_program` (or any role that includes them);
- `EXECUTE` on `lo_export`, `lo_import`, `pg_read_file`, `pg_read_binary_file` and the other server-file functions;
- `SUPERUSER`, `CREATEROLE`, `REPLICATION`, `BYPASSRLS`.

Do not expose these extensions to it. They are not covered by any read-only transaction:

- `dblink` and `postgres_fdw` open connections from your database server to other servers, and keep that state on the session;
- `adminpack` (`pg_file_write` and friends) writes files on the server.

If one is installed, `REVOKE EXECUTE` on its functions from `PUBLIC` (see the check below: `dblink_connect` is executable by every
role by default). If you use row-level security, give the role the policies it needs; never `BYPASSRLS`.

### Check it

```sql
SELECT rolname, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls
FROM pg_roles WHERE rolname = 'helio_reader';          -- all f

SELECT pg_has_role('helio_reader', 'pg_write_server_files', 'member'),
       pg_has_role('helio_reader', 'pg_read_server_files', 'member'),
       pg_has_role('helio_reader', 'pg_execute_server_program', 'member');  -- all f

SELECT has_function_privilege('helio_reader', 'lo_export(oid,text)', 'EXECUTE'),
       has_function_privilege('helio_reader', 'lo_import(text)', 'EXECUTE'),
       has_function_privilege('helio_reader', 'pg_read_file(text)', 'EXECUTE');  -- all f

SELECT has_table_privilege('helio_reader', '<schema>.<table>', 'INSERT');       -- f
```

`psql`'s `\du helio_reader` shows the same attributes. Verified on PostgreSQL 18.6: with this role `lo_export`, `lo_import`,
`pg_read_file`, `COPY ... TO '<file>'` and `COPY ... TO PROGRAM` are all refused (`permission denied`), `INSERT` is refused, and
`dblink_connect_u` is refused. `dblink_connect` is the exception: it is executable by `PUBLIC` and a non-superuser only needs to
supply a password in the connection string, so revoke it as above.

## MariaDB / MySQL

```sql
CREATE USER 'helio_reader'@'<helio host or %>' IDENTIFIED BY '<a long random password>';
GRANT SELECT ON <db>.* TO 'helio_reader'@'<helio host or %>';   -- or per table
```

Grant nothing else. In particular never grant:

- `FILE` (it lets `SELECT ... INTO OUTFILE` / `INTO DUMPFILE` write files on the server and `LOAD_FILE()` read them);
- `SUPER` and the administrative privileges that replaced it (`READ_ONLY ADMIN`, `SET USER`, and so on);
- `EXECUTE` on stored procedures or functions that write. Since HEL-1943 Helio's lexical guard refuses `CALL` (and the JDBC
  `{call ...}` escape) on mysql, because a procedure that does its own transaction control can write even inside a read-only
  transaction. Withholding `EXECUTE` stays as defence in depth: with no grant the role cannot call them at all.

### `secure_file_priv`

Set `secure_file_priv` on the server to a **dedicated directory**. **Never leave it empty**: an empty value means no restriction at
all. Verified on MariaDB 13.0.2:

- unset or empty: a user holding `FILE` wrote `INTO OUTFILE` to any directory the server could write, and `LOAD_FILE('/etc/hostname')`
  returned the file;
- `--secure-file-priv=<dir>`: the same user was refused outside `<dir>` (error 1290), `LOAD_FILE` outside it returned `NULL`, and
  writes inside `<dir>` worked;
- `--secure-file-priv=NULL` is **not** how MariaDB disables it: the server logged "Failed to normalize the argument for
  --secure-file-priv" and did not start (so did a path that does not exist). Use a dedicated directory that nothing else reads.
  (MySQL documents `NULL` as the way to disable import and export there; that was not checked here.)

`secure_file_priv` is a server start option, not something a role can change.

### Check it

```sql
SHOW GRANTS FOR 'helio_reader'@'<host>';   -- USAGE on *.* and SELECT on the databases or tables only
SHOW VARIABLES LIKE 'secure_file_priv';    -- a directory path, never empty
```

Verified on MariaDB 13.0.2 with this user: `INTO OUTFILE` and `INTO DUMPFILE` are refused (error 1227, needs `FILE`), `LOAD_FILE()`
returns `NULL`, `CALL <procedure>` is refused (error 1370, no `EXECUTE`; the procedure did not run), and `INSERT`, `CREATE TABLE`
and `SET GLOBAL read_only=0` are all refused.

## Cutting access off

Revoking a role's `LOGIN` (or changing its password) does **not** end sessions that are already open, and Helio keeps a saved
PostgreSQL source's connections pooled: an idle connection lives up to 5 minutes and any connection up to 30 minutes. Verified:
after `ALTER ROLE helio_reader NOLOGIN` an open session kept running, while a new login was refused. If you must cut access at
once, also end Helio's sessions:

```sql
SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename = 'helio_reader';
```

On MariaDB/MySQL, `KILL` the user's connections from `SHOW PROCESSLIST`. Deleting the source in Helio closes its pooled connections
on the server that handled the delete; other Helio servers close theirs within 10 minutes.

## Residual risks

Copied from the read-only guard's release notes (HEL-547, PR #1333). Roles are the mitigation for each.

- mysql (and unknown-dialect) `CALL` is refused since HEL-1943, including the JDBC `{call ...}` escape, with
  `Query must be read-only: CALL statements are not permitted`: a stored procedure that does its own transaction control
  (`COMMIT; START TRANSACTION READ WRITE; ...`) writes past the read-only transaction on MySQL/MariaDB. An existing mysql
  source whose query is a `CALL` now fails until rewritten as a `SELECT`. PostgreSQL refuses this inside a transaction
  (`invalid transaction termination`) and keeps `CALL`. Defence in depth: no `EXECUTE` on such procedures.
- MySQL older than 5.6.5, and MySQL-compatible engines without read-only transactions (for example TiDB with default settings),
  refuse every query and every connection test, because the read-only step fails closed.
- PostgreSQL `COPY ... TO file` and MySQL `SELECT ... INTO OUTFILE` are not stopped by the read-only transaction. The lexer refuses
  both; the server-side mitigation is `pg_write_server_files`, the `FILE` privilege and `secure_file_priv` as above.
- File-writing or remote-execution functions called inside a `SELECT` (`lo_export`, adminpack `pg_file_write`, `dblink_exec`) are not
  stopped by any layer in Helio. Mitigation: the role has no `EXECUTE` on them, and those extensions are not exposed to it.
- Pooled PostgreSQL connections are reset between reads, but a few kinds of session state survive `DISCARD ALL`: the random-number
  seed (`setseed`) and connections held by extensions such as `dblink`. A pool never crosses sources, credentials or owners, so this
  state stays inside one source's own connection. Not exposing `dblink` to the role removes the second case.

## Reading only new rows

A source set to "Only new rows" needs no further grant: it reads with the same `SELECT`, wrapped as a subquery. Put an index on
the column that shows which rows are new, or every read sorts the whole result. On MySQL these reads run in UTC. What else an
owner has to know is in the connectors README (`backend/src/main/scala/com/helio/domain/connectors/README.md`, "Incremental SQL
sources").
