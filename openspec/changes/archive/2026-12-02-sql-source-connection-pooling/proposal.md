## Why

Every SQL read (preview, refresh, every pipeline run) opens a brand-new JDBC connection and tears it down, which is wasteful for a live PostgreSQL warehouse polled on refresh and on scheduled runs. HEL-547 made each query run in a server-enforced read-only transaction, but users still get no guidance on what database role to give Helio, and HEL-547's PR left several residual write paths (file-writing functions, `COPY TO`, MySQL `CALL`) whose only mitigation is a least-privilege role.

## What Changes

- Saved **postgresql** SQL sources reuse pooled connections across preview, refresh, pipeline-run fetches and the source-sample read (`GET /api/data-sources/:id/sample`, which loads through the pipeline engine) instead of opening one per query. Pools are per source and per credential fingerprint, bounded in size, idle time, lifetime and overall count, and closed when the source is deleted or its connection config changes.
- Every new physical connection still goes through the existing connect chokepoint (config-shape check, host egress check, and the socket-level egress check of the address actually connected to). Every borrow re-checks the host, rolls back any open transaction, resets session state, and re-enters the HEL-547 read-only transaction before the query runs; a connection whose reset fails is discarded, never reused.
- Unsaved configs (infer, test-connection, create-time sampling, pipeline-proposal analyze) and the `mysql` dialect keep today's one-connection-per-query behaviour.
- A least-privilege role guide for SQL sources (PostgreSQL and MariaDB/MySQL), linked from the README and the SQL source form, naming HEL-547's residual risks.

## Capabilities

### New Capabilities

- `sql-connection-pooling`: reuse of database connections for saved postgresql SQL sources, with isolation, per-borrow read-only and reset guarantees, egress re-validation, and bounds.

### Modified Capabilities

- `sql-database-connector`: preview and refresh obtain their connection per `sql-connection-pooling` (MODIFIED; they no longer always open a new connection), and the frontend SQL Database tab gains least-privilege role help text naming the role guide (ADDED).

## Impact

- Backend: `backend/src/main/scala/com/helio/domain/connectors/` (new pool + registry; `SqlConnectorDriver` gains a pooled execute path), `SourceService` (preview/refresh of saved sources), `InProcessPipelineEngine` (run fetch), `DataSourceService.delete` (local eviction). No migration, no API shape change, no new dependency.
- Frontend: `frontend/src/features/sources/ui/forms/SqlTab.tsx` help text (+ its test).
- Docs: new `docs/sql-source-roles.md`, linked from `README.md` and `docs/README.md`.
