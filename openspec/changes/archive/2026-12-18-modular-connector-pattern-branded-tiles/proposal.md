## Why

The v0.10 Connectors milestone will add Google Sheets, BigQuery, Snowflake, S3 and GCS. A connector layer already exists
(`ConnectorDriver`, `ConnectorRegistry`, REST and SQL drivers), but its layering is implicit: nothing names a transport,
nothing describes a brand, the README does not say how to add a connector, and the source-type picker is a row of text
buttons. The owner wants one modular pattern first: transports, a thin branded layer, sources on top, and branded tiles.

## What Changes

- Name the transport layer: every registered kind declares a `transport` (`http`, `sql`, `file`, `manual`).
  `GET /api/connector-types` and helio-mcp `list_connector_types` gain an additive `transport` field.
- Add a declarative brand layer: `ConnectorBrand` entries (id, display name, kind, transport, auth types, icon, default
  base URL, logo-usage record) in `ConnectorBrandRegistry`, served by a new `GET /api/connector-brands`. This change
  ships seven generic brands with plain icons, one per current source kind. No third-party logo ships.
- Add an auth-type vocabulary (`none`, `bearer`, `api_key`, `basic`, `oauth2`) where `oauth2` is declared but not
  implemented. Stored connector rows and every create path are unchanged.
- Add a sync-marker seam: `SyncMarker` (`Since` / `Cursor`) as an optional, ignored parameter on every source read
  (SPI `fetch` and the run-path REST/SQL reads) for HEL-606; runs pass none.
- Replace the Add Source modal's "Source type" button row with an accessible tile picker driven by the brands,
  selecting a brand id, mounted once above the name field.
- Rewrite the connectors README: the layer map and a step-by-step "how to add a connector", with Google Sheets worked.

The full map of what exists today (transport pieces, where auth lives, how a kind is registered end to end) is in
design.md, "Current map".

## Non-goals

- Building Google Sheets, BigQuery, Snowflake, S3 or GCS, or shipping any third-party logo.
- OAuth flows (HEL-595 / HEL-492) and incremental sync (HEL-606).
- Moving or renaming the existing REST/SQL driver files, or any behaviour change to them.
- A stored-shape change or a migration.
- A tile step in the Add Connector modal (only REST connectors are stored today; see design D6).

## Capabilities

### New Capabilities

- `connector-brands`: declarative brand entries, the brand registry route, logo-usage record, and the tile picker.

### Modified Capabilities

- `connector-registry`: every connector-types entry declares its transport.
- `connector-spi`: the auth-type vocabulary and the sync-marker seam on `fetch`.

## Impact

Backend `domain/connectors/` (new brand, transport, auth, sync-marker files; README), `api/protocols/sources`,
`api/routes/sources/ConnectorRoutes`; frontend `features/sources/ui/SourceTypeToggle` and a new tile component;
`schemas/sources/`; `shared-test-fixtures/connector-brands/`; helio-mcp `list_connector_types` description and types;
helio-api-contract skill. No migration, no deploy.
