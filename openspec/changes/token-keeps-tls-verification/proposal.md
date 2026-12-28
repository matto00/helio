## Why

An access token can switch a SQL source from verified to unverified TLS while Helio keeps the stored password. The next read then sends that password to a host nobody checked. The owner decided on 2026-12-26 that this is done in the app only, the same rule HEL-2274 set for moving a Connector that has a credential.

## What Changes

- `PATCH /api/data-sources/:id` with an access token answers `403` when it would weaken `tlsMode` on a SQL source that has a stored password. Nothing is written and the source is not read.
- The decision is made on the locked row, so a token's edit that raced with the owner turning verification on can't turn it off again.
- A rename writes only the name. Until now it wrote the whole config back, so a rename (also through a patch set, its rollback or its undo) could restore the older `tlsMode`.
- Unchanged: a signed-in session, strengthening, an unchanged value sent back, every other key, and creating a new source.
- The helio-mcp `update_data_source` text, the request schema's description and the API reference say so.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `sql-connection-tls`: an access token can't weaken a source that keeps its password.
- `source-config-edit`: a rename leaves the stored config alone.

## Impact

Backend: `SqlTlsMode`, `DataSourceWriteOps`, `SourceConfigEditService`, `DataSourceService.update`. helio-mcp: text of one tool. No migration, no frontend change, no new endpoint.
