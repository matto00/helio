## Why

On MySQL/MariaDB a SQL source's stored query `CALL p()` can still write when the procedure does its own transaction
control (`COMMIT; START TRANSACTION READ WRITE; ...`): the server read-only transaction (HEL-547 D6) does not stop it.
HEL-547's final skeptic proved it live. SQL queries can be authored by the assistant and by proposals, so the guard
must not rely only on the customer's role. Owner ruling 2026-12-05 (HEL-1943 AC1): refuse `CALL`.

## What Changes

- **BREAKING:** the read-only guard refuses a statement whose first keyword is `CALL` for `mysql` and unknown dialects,
  including the JDBC escape forms `{call p()}` and `{? = call p()}`, with a fixed message. An existing mysql source whose
  stored query is a `CALL` fails on refresh, preview, infer, run and connection test until rewritten as a `SELECT`.
  PostgreSQL is unchanged.
- The connection probe's mapping from `SqlQueryRefusedException` to its specific message is pinned by a test.
- The archived HEL-547 design's Risks line claiming the read-only transaction refuses writes through `CALL` is corrected.
- `docs/sql-source-roles.md` says `CALL` is refused on mysql; its Residual risks entry is rewritten.

## Capabilities

### New Capabilities

### Modified Capabilities
- `read-only-sql-guard`: `CALL` (and the JDBC call escape) is rejected for mysql and unknown dialects instead of accepted.

## Impact

- `backend/src/main/scala/com/helio/domain/connectors/ReadOnlySqlGuard.scala` (and possibly `ReadOnlySqlLexer.scala`).
- Tests under `backend/src/test/scala/com/helio/domain/connectors/` (guard spec's "keeps ... CALL accepted" case flips).
- Docs: `docs/sql-source-roles.md`; archived `openspec/changes/archive/2026-12-01-shared-readonly-sql-guard/design.md`.
- No API shape, schema, migration or frontend change. Existing mysql CALL sources break (disclosed in the PR).

## Non-goals

- PostgreSQL `CALL` behaviour (pg already refuses transaction control inside a procedure called in a transaction).
- Writing stored functions inside `SELECT` (already refused by the read-only transaction; MySQL functions cannot
  commit).
- Other residual risks disclosed by HEL-547 (`COPY TO`, `INTO OUTFILE`, `lo_export`, `dblink_exec`, TiDB).
- Detecting or migrating existing mysql sources that use `CALL`.
