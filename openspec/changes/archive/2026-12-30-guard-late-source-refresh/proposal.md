## Why

A read of a source's columns (a refresh, or the read an edit starts) uses the settings it loaded at its start and stores what it found by
source id alone. If the settings are edited in between, the old settings' columns replace the new ones, and the page, the pipelines and the
drift warnings then describe a source that no longer exists. Reproduced: `evidence/red-late-refresh.txt`.

## What Changes

- The one database write of found columns takes the source **as it was read** and, on the locked row, stores nothing if a setting that shapes
  the columns has changed since. The check is in the database transaction, so it holds across backend instances. No migration.
- The late refresh answers `409` with "This source changed while it was being read; try again".
- An edit whose own read ends after a second edit answers as an edit whose read failed: saved, with that text in `fetchError`, and with the
  source as it is now.
- A rename, a row-cap or paging change (settings that do not shape the columns) does not refuse a read.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-config-edit`: found columns are stored only while the settings they were read with are still in force.

## Impact

Backend: `DataSourceWriteOps.upsertInferredSchema` (signature and result) and its callers under `services/sources`. The API contract notes. No
schema, frontend or helio-mcp change: the page already shows a refused refresh's own text, and helio-mcp has no refresh tool.

## Non-goals

- Two reads with the same settings: the last to end is stored, as today.
- An edit of the connector a REST source uses (its address or sign-in): that is not a setting of the source.
- Two edits that overwrite each other's settings (each is laid over the settings it read).
