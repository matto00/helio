## Why

The only read-only check on a SQL source is one regex (`SqlConnectorDriver.checkQuery`) over seven keywords, applied
only where a query is accepted, never where it runs. It misses `MERGE`, `COPY`, `GRANT`, `SELECT ... INTO`, stacked
statements and comment-hidden text, and the connection test opens a socket without proving the session can query.
Future dialect connectors (HEL-425) need one guard to adopt rather than each re-deriving it.

## What Changes

- A shared, dialect-aware read-only guard (postgresql, mysql) that keeps the old keyword check verbatim and adds:
  statement splitting on `;` outside literals and comments (one statement only, trailing `;` allowed), comment and
  literal masking before the new checks, a leading-keyword denylist of write/privileged statements, and a reject on
  `INTO` (`SELECT ... INTO`, `INTO OUTFILE`, `MERGE INTO`). Unterminated literals or comments are refused.
- Every path that accepts or runs a `sql` query calls it: create, infer, test, proposal analyze/apply, and the
  driver's own execute (preview, refresh, pipeline runs) as a run-time re-check.
- A shared connection probe: `testConnection` runs the guard on the configured query, connects, runs `SELECT 1`,
  and returns a normalized ok/error with curated messages and no credential.
- The helio-mcp SQL tool description names the new rules.
- **Owner-approved compat exception (2026-12-01):** a mysql query containing a `/*!` or `/*M!` executable comment is
  refused.

## Capabilities

### New Capabilities
- `read-only-sql-guard`: the shared read-only guard and SQL connection probe every SQL-family connector routes through.

### Modified Capabilities
- `connection-test-endpoint`: a successful SQL connection test now means a `SELECT 1` probe succeeded.

## Non-goals

- New connector kinds (postgres/bigquery/snowflake) — none exist (see ticket.md "Restated scope").
- Pooling and least-privilege role documentation — HEL-534 (its read-only-transaction piece is folded in here by
  owner ruling 2026-12-01; see design D6).
- Server-side file/remote-exec functions inside a `SELECT` (`lo_export`, `dblink_exec`) and `COPY TO`/`INTO OUTFILE`
  beyond the lexer: no layer here stops them at the server; least-privilege roles are the mitigation.
- Any API shape change, migration or frontend change.

## Impact

Backend `domain/connectors` (new guard + probe, `SqlConnectorDriver`), `SourceService`, `PipelineProposalService`,
`PipelineProposalAnalyze`; tests; `helio-mcp/src/tools/write.ts` description text. No migration, no new API.
