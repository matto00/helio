# HEL-504: GoogleSheetsSource connector: sheet/range read + schema inference + routes wiring

## Description

With the Sheets OAuth grant + token store in place (HEL-492) and the Connector SPI (HEL-449), this ticket adds the actual Google Sheets connector: read a selected spreadsheet + tab + A1 range via the Sheets API, treat the header row as column names, and produce typed rows the schema-inference facade (HEL-473) consumes.

The ticket (written 2026-07-22, before HEL-2181 and HEL-492 merged) says it follows the typed-source pattern: sealed subtype in `DataSource.scala`, `kind` string added to `DataSourceKind`, typed config, create dispatch in `SourceRoutes.scala`, service logic in `SourceService.scala`, wire projection + redaction in `DataSourceProtocol.scala`, typed config decode in `DataSourceConfigCodec.scala`. The driver brief directs that where this disagrees with `backend/src/main/scala/com/helio/domain/connectors/README.md` (HEL-2181, corrected by HEL-492), the README wins and the proposal says so.

## Scope (as filed)

* Domain: `GoogleSheetsSource` sealed subtype + `GoogleSheetsSourceConfig(spreadsheetId, tab, range)`; add `"google_sheets"` to `DataSourceKind`. No DB migration — `data_sources.source_type`/`config` already hold arbitrary kind + JSON config.
* Connector class implementing the Connector SPI (`testConnection`/`inferSchema`/`fetch`): call `https://sheets.googleapis.com/v4/spreadsheets/{id}/values/{range}` with the user's access token (refreshed via the HEL-492 helper); map the header row → column names, subsequent rows → JsObjects.
* Schema inference: funnel rows through the HEL-473 facade (header-row → columns, values → inferred types).
* Routes: `google_sheets` create dispatch; create returns the standard fetch-error envelope (HEL-468) — `dataType: null` + `fetchError` if the sheet is unreadable/unauthorized.
* Protocol: projection + redaction (no token in response); the source references the stored token, never embeds it.
* Refresh: full re-read of the configured range.

## Acceptance criteria

* Creating a Google Sheets source with a valid `{spreadsheetId, tab, range}` reads the range, infers columns from the header row, and creates the companion DataType. (Restated at planning, design-gate CR4: HEL-904 retired the DataType companion row; the inferred schema is stored on the source itself, `data_sources.inferred_schema`, and returned as the create envelope's `inferredSchema`. That is what this criterion now checks.)
* Auth uses the stored per-user token (refreshed on expiry); a missing/unauthorized grant yields the fetch-error envelope, not a 500.
* Read-only: only the `.readonly` scope is used; no write to the sheet.
* The stored token / any credential never appears in the source response (redaction verified).
* ScalaTest with the Sheets API mocked (override-hook pattern like `RestApiConnector`'s `fetchOverride`).
* Backward-compatible: additive; existing sources unaffected; `DataSourceKind.parseKind` still round-trips.

## Driver brief additions (claims verified at planning)

* Use `GoogleSheetsTokenProvider.accessTokenFor(userId)`; do not build a second token path.
* Decide and state whether `ConnectorAuthType.OAuth2` flips to `implemented = true`.
* Production grant flow answers 503 until owner deploy steps are done; out of scope. A missing grant gives the fetch-error envelope, never a 500.
* A Sheets source must actually run in a pipeline (run path: `EngineSourceLoadOps` → `RestApiConnectorDriver.fetchInUnit` / `SqlConnectorDriver.fetchPooled`, never SPI `fetch`), not only on create.
* Live proof with the Sheets API mocked; no real Google account or token. Tokens never appear in any response or log.
* No Google Sheets logo or picker tile (HEL-514). A backend brand entry without a logo asset is allowed if creation needs it.
* Fix the README in this PR if it is wrong against the code.

## Out of scope

* Config UI + MCP create tool (HEL-514).
* Multi-tab union, empty-cell/mixed-type hardening, refresh semantics (HEL-518); incremental sync (HEL-606).
