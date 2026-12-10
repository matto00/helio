## Why

HEL-1864 grandfathered every pre-existing SQL source as `tlsMode: "insecure"` and warns on the detail panel, settings
form and create form, but the `/sources` list shows nothing. An owner cannot see from the list which SQL sources still
have TLS verification off without opening each one.

## What Changes

- The `/sources` list table shows a warning badge in the name cell of every SQL source whose `tlsMode` is
  `insecure`, using the shared `WarningBadge` treatment that `PagingStoppedEarlyBadge` already uses (same class,
  `--app-warning` token, icon + text, `role="img"` with an accessible name).
- The badge's accessible name is the one HEL-1864 warning sentence (`SQL_TLS_WARNING`, pinned to
  `shared-test-fixtures/sql-tls/warning.json`).
- A `verify` SQL source, a SQL source with no stored `tlsMode` (reads as verify) and every non-SQL source show no badge.
- Frontend only: the list payload already carries `config.tlsMode` for SQL sources. No API, schema or migration change.

## Non-goals

- No change to the detail panel, settings form, create form or their warning styles (other lanes own those files).
- No change to helio-mcp listings, the API, the JSON schemas or the grandfathering migration.
- No bulk "turn verification on" action from the list.

## Capabilities

### New Capabilities

### Modified Capabilities
- `sql-connection-tls`: adds the source list to the surfaces that flag an `insecure` SQL source.

## Impact

- `frontend/src/features/sources/ui/SourceListTable.tsx` (renders the badge), a new small badge component in
  `frontend/src/features/sources/ui/`, and jest tests next to them.
