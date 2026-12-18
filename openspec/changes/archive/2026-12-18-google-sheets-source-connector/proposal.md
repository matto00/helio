## Why

HEL-492 stores a per-user, read-only Google Sheets grant, but nothing reads a sheet with it. A user cannot yet turn a
spreadsheet range into a source with an inferred schema, or into a pipeline input. This change adds that read, end to end on the backend.

## What Changes

- **Deviation from the ticket, by the connectors README (HEL-2181/HEL-492).** The ticket asks for a new
  `google_sheets` kind (sealed subtype, `DataSourceKind`, its own SPI driver and engine branch). The README models
  Google Sheets as a brand on the existing `rest_api` kind and HTTP transport, so retries, rate limits, timeouts, the
  SSRF guard, row caps and the pipeline run path come from the transport. This change follows the README: a Sheets
  source is a `rest_api` source whose Connector authenticates with the owner's Google grant.
- **Deviation from the ticket, stale criterion.** The ticket's "creates the companion DataType" predates HEL-904, which
  retired the DataType companion row. The inferred schema is stored on the source (`inferred_schema`) and returned as
  the create envelope's `inferredSchema`; that is what this change delivers and tests.
- A `rest_api` Connector may declare `authType: "oauth2"` with `oauthProvider: "google_sheets"`. It needs no
  credential; each read takes the connector owner's access token from the HEL-492 token provider (refreshed when it
  expires within 60 s). Its base URL is fixed to the Sheets API, and every request it issues is a bodiless `GET`.
- A REST source on such a Connector is created from `{spreadsheetId, tab, range}`. The server derives the request
  (A1 range, unformatted values, rows) and a new `header_row` row shape turns the header row into column names and
  each later row into one object.
- A missing, revoked or unavailable grant is a curated read error: the create envelope (`fetchError`), a failed
  preview or run, never a 500. No token reaches a response or a log line.
- `ConnectorAuthType.OAuth2` becomes `implemented = true`: a create path accepts it (Sheets provider only; generic
  REST OAuth2 stays HEL-595).
- The connectors README is corrected against the code (no brand entry yet, how the token is wired, the row shape).

## Capabilities

### New Capabilities

- `google-sheets-source`: reading a Google Sheets range as a REST source through the owner's Google grant: connector
  shape, source creation, header-row shaping, run-path reads, read-only and redaction guarantees, error envelope.

### Modified Capabilities

None. Existing REST, SQL and file sources behave as before; the new row shape and auth type are opt-in.

## Impact

- Backend: `domain/connectors` (auth shape, resolver, composer guard, row shaping, a token-source seam),
  `services/sources` (connector create/update, Sheets source normalisation), `app/Main` + `api` wiring.
- Contract: `schemas/sources/*` (REST config `rowShape`, connector auth shape), the helio-api-contract skill.
- No migration, no new kind, no new dependency. `DataSourceKind` and `ConnectorRegistry` are unchanged.

## Non-goals

- No brand registry entry, logo or picker tile, and no brand-aware create sites (HEL-514); no config UI or MCP tool.
- Multi-tab union, empty-cell and mixed-type hardening, refresh semantics (HEL-518); incremental sync (HEL-606).
- Generic REST OAuth2 (HEL-595). Production grant-flow deploy steps (owner).
