## Why

HEL-504 shipped the Google Sheets read path and HEL-492 the per-user read-only Google grant, but neither has a way in:
a user cannot pick Google Sheets in the Add source picker, cannot grant access from the UI, and an agent has no MCP
tool to create a Sheets source. HEL-2181 also left the connector create sites hardcoded to plain `rest_api`, which
must become brand-aware before a second HTTP brand (Sheets now, BigQuery in HEL-527) can ship cleanly.

## What Changes

- **Brand-aware create sites (HEL-2181 carry-over).** `ConnectorAuthShape` gains an optional `brand` (round-tripped,
  old rows still read). `AddSourceModal` passes the selected brand down; `ConnectorSelectField` shows only connectors of
  that brand (generic REST shows unbranded ones); `CreateConnectorModal` and `InlineConnectorSetup` take a brand,
  pre-fill its `defaultBaseUrl`, limit the credential field to the brand's auth types and write `config.brand`.
  The brand-kind test uses a brand whose kind is not `rest_api`.
- **Google Sheets brand.** A `google_sheets` entry in `ConnectorBrandRegistry`, the shared fixture and
  `FALLBACK_CONNECTOR_BRANDS`: kind `rest_api`, transport `http`, auth `oauth2`, base URL pinned to the Sheets API,
  a recorded logo-usage check and either the official Sheets icon (unmodified) or a plain icon.
- **Google Sheets source form.** Spreadsheet (id or URL), tab and A1 range; the request is derived server-side from
  `parameters {spreadsheetId, tab, range}` (HEL-504). The fetch-error envelope shows inline.
- **Grant step in the UI.** Status via `GET /api/google-sheets/oauth`; "Connect Google Sheets" calls
  `POST /api/google-sheets/oauth/start` and follows the consent URL; the callback now lands on `/home?googleSheets=<status>` (a page the app serves), which
  is consumed and the user is returned to where they were with the form restored. Disconnect via
  `DELETE /api/google-sheets/oauth`. `503 GOOGLE_SHEETS_UNAVAILABLE` shows a curated "not available yet" state.
- **Deploy wiring.** None (driver ruling 2026-12-21: Google Sheets ships OFF in the next release). `.github/workflows/cd-backend.yml` is
  unchanged and `GOOGLE_SHEETS_REDIRECT_URI` stays unset in production; a separate ticket will turn it on behind a config object. The
  helio-env-vars skill documents the variable as optional and unset; owner console steps (to do before it is ever set) are in the PR body.
  No cloud or prod change from the lane.
- **MCP.** `create_google_sheets_data_source` in helio-mcp: `{name, spreadsheetId (id or URL), tab, range}`; reuses or
  creates the caller's Sheets connector; returns the create envelope (`source`, `inferredSchema?`, `fetchError?`); never a token.
- **HEL-504 leftovers.** Each of the four verified; the UI one (masked placeholder for a credential-less connector in
  the Edit modal) fixed; the rest listed in the PR.
- README of `domain/connectors/` updated to describe what now exists.

## Capabilities

### New Capabilities
- `google-sheets-source-ui`: the Add source flow for Google Sheets, including the grant handoff, return, disconnect
  and the unavailable state.

### Modified Capabilities
- `connector-brands`: brand-aware create sites, `config.brand`, the Google Sheets brand entry and its logo record.
- `mcp-data-source-tools`: the Google Sheets create tool.
- `google-sheets-oauth-grant`: the callback redirects to `/home` instead of `/`.

## Impact

- Backend: `ConnectorAuthShape`, `ConnectorBrandRegistry` (+ `ConnectorBrand` if a field is added), connector
  protocol/schema, connector-brand schema and shared fixture, `domain/connectors/README.md`. No migration.
- Frontend: `features/connectors` (brands, icons, create/edit modals, inline setup), `features/sources` (modal, picker,
  form, connector select, services/types), a Google Sheets grant service + return hook, a logo asset if allowed.
- helio-mcp: a new tool module, `helioApi/sources.ts`, registration and tests. Not deployed.
- Docs: `.claude/skills/helio-env-vars`, `helio-api-contract`. `.github/workflows/cd-backend.yml` is NOT touched (driver ruling 2026-12-21).
- Overlap: HEL-527 (BigQuery) touches the brand registry, picker, `AddSourceModal` and helio-mcp `write.ts`.
