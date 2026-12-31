## Why

A SQL source reads its whole query, at most its row cap, on every run. On a table that only grows, a run therefore either re-reads everything or never sees the new rows.
HEL-606 and HEL-609 built a store that keeps and adds rows, for webhook sources only.

## What Changes

- A SQL source can be set to read only new rows, with a cursor column (a date, a time stamp or a growing number). `replace` stays the default and behaves as today.
- A real run or a refresh first syncs: it reads the rows at or beyond the last value, stores them with the new value in one transaction, and then the run reads the stored rows.
- Previews, samples, dry runs, column detection and connection tests never write.
- The source form, the edit form and the source page show the setting, its state, and "Start over". Rows are only removed after a confirmation.
- V180 adds the cursor to `source_row_state`.

## Capabilities

### New Capabilities

- `sql-incremental-sync`: the setting, the sync, its rules at the highest value, its refusals, its state and what clears it.

### Modified Capabilities

- `source-config-edit`: a SQL source's editable keys and the explicit choice about stored rows.
- `incremental-source-sync`: the store is no longer for webhook sources alone.

## Impact

- Backend: SQL connector (wrapped reads), a sync service, the row store's append, run executor, source create, edit, refresh and preview, two owner-only routes. Migration V180.
- Frontend: SQL form, SQL edit form, source page. Schemas, API contract skill, connectors README, helio-mcp types.
- Access: an editor's run of a shared pipeline can now add rows to the owner's source (owner decision 4). The owner merges this PR.

## Non-goals

- Key columns with first or newest for SQL sources (HEL-2327). REST sources (HEL-2280). Text columns as cursor. Noticing deleted or changed older rows.
