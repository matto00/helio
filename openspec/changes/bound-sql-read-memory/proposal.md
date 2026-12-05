## Why

A SQL source read bounds its row count (`setMaxRows`, up to the 25,000-row ceiling since HEL-1012) but not the size of
a value: `SqlConnectorDriver.queryRows` materialises every `text`/`bytea`/`json` cell with `getString`, and with no
fetch size the JDBC driver buffers the whole result before the first row is read. One wide table can exhaust the
768 MB prod heap and take the instance (and every other tenant's runs on it) down with an OOM.

## What Changes

- A SQL read streams its result in bounded batches (PostgreSQL: a fetch size inside the read-only transaction it
  already opens; MySQL: row-by-row streaming).
- The JDBC driver refuses an oversized row or batch BEFORE allocating it (PostgreSQL `maxResultBuffer`, MySQL
  client `maxAllowedPacket` below the 16 MiB packet size), so a single huge value can never be read into the heap.
- The read keeps a running estimate of the heap its kept rows occupy and refuses, with a curated message naming the
  source and the limit, as soon as the estimate would pass a stated per-read budget of 192 MB.
- Every SQL read path shares this one choke point: pipeline runs (and dry runs), the source sample, preview, refresh,
  schema inference and create.
- The new limits are defined only in `SourceReadLimits`. Runs, dry runs and the source sample report a refusal as a
  curated limit error naming the source (not "Pipeline execution failed"), with no engine edit; refresh, preview,
  inference and create show the same curated message for the source being edited.
- Worst-case and realistic shapes are measured before and after in HEL-1012's `measurements.md` format.
- CLAUDE.md's "Per-source read limits" text is updated to describe the SQL bound.

No API, schema or config change: no new source field, no migration.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-read-limits`: adds requirements bounding a SQL read's heap (a per-row/batch byte cap enforced before
  allocation, and a per-read kept-heap budget with a curated refusal). ADDED requirements only; no existing
  requirement text changes.

## Impact

- Code: `backend/src/main/scala/com/helio/domain/connectors/` (the SQL query loop, connection properties for the
  unpooled and pooled paths, failure mapping), `domain/engine/SourceReadLimits.scala` (constants and limit-message
  recognition; edited only after HEL-1961 merges).
- Tests: new SQL heap measurement spec and driver/limit specs (embedded PostgreSQL in CI; MySQL behaviour proven
  through the driver's own size check, see design).
- Docs: CLAUDE.md "Per-source read limits" bullet.
- Behaviour: a SQL read that today OOMs (or nearly) now fails with a curated message. A realistic read (the shapes in
  design D6) is unchanged.
