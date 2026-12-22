# HEL-514: Google Sheets connector: config UI + MCP create tool

## Description

The Google Sheets connector backend (HEL-504) needs a config UI and an MCP create tool so both humans and agents can create Sheets sources. Existing source forms live in `frontend/src/features/sources/ui/*SourceForm.tsx` (with `AddSourceModal.tsx` + `SourceTypeToggle.tsx` selecting kind, `sourcesSlice.ts` + `services/dataSourceService.ts` + `types/dataSource.ts` for state/service/types). MCP create tools live in `helio-mcp/src/tools/write.ts` + `helio-mcp/src/helioApi.ts` (see `createRestDataSource`/`createSqlDataSource`).

(Premise note, 2026-12-18: this ticket predates HEL-2181, HEL-492 and HEL-504. `SourceTypeToggle` was replaced by `SourceBrandPicker` and the brand registry; forms live in `frontend/src/features/sources/ui/forms/`; MCP source tools live in `helio-mcp/src/tools/writeSources.ts` and `helio-mcp/src/helioApi/sources.ts`. A Sheets source is a `rest_api` source on an `oauth2`/`google_sheets` connector, not a new kind. Where this ticket and `backend/src/main/scala/com/helio/domain/connectors/README.md` disagree, the README wins.)

## Scope

* Frontend Google Sheets form: fields for spreadsheet (URL or id), tab, and A1 range; a "Connect Google Sheets" affordance that triggers the HEL-492 consent flow if the user has not granted the scope; register it in the brand picker; add types + slice + service wiring. Follow DESIGN.md.
* Surface the fetch-error envelope inline (bad range / no grant) like the REST/SQL forms.
* MCP: `create_google_sheets_data_source` tool taking `{ name, spreadsheetId, tab, range }` (spreadsheet id or URL); description states it is read-only, that tokens are redacted, and that it returns the fetch-error envelope on failure, mirroring the existing create tools' docs.

## Acceptance criteria

* A user can add a Google Sheets source end-to-end from the UI, including the OAuth grant handoff when not yet authorized.
* The MCP tool creates a Sheets source and returns the companion DataType or the fetch-error envelope; credentials never appear in the tool result.
* The kind appears in the source picker via the HEL-2181 brand registry.
* Jest test for the form; MCP tool covered by the existing tool-registration test pattern.
* Backward-compatible.

## Folded-in scope (driver brief, 2026-12-18; owner decisions recorded on the ticket)

1. HEL-2181 carry-over: brand-aware create sites. `CreateConnectorModal`, `InlineConnectorSetup` and `ConnectorSelectField` take a brand instead of hardcoding `rest_api`. `config.brand` is added to `ConnectorAuthShape`, with a read-back test proving rows written before this change still read. The test proving the form follows a brand's kind uses a brand whose kind is not `rest_api`, so a look-up-by-kind mutant dies (mutant shown red).
2. The Google Sheets brand entry, tile and logo. Google's published brand rules for the Sheets product icon are checked and recorded in `LogoUsage.Checked`; the official asset ships unmodified, or a plain icon ships if the rules cannot be found or forbid this use.
3. The grant step in the UI: a user with no Google grant goes through `POST /api/google-sheets/oauth/start` and back, and lands where they were. Disconnect via `DELETE /api/google-sheets/oauth`. The grant's `503 GOOGLE_SHEETS_UNAVAILABLE` shows a curated "not available yet" state, not a raw error.
4. `GOOGLE_SHEETS_REDIRECT_URI` is added to the deploy step of `.github/workflows/cd-backend.yml`; the helio-env-vars skill is updated; the exact owner console steps go in the PR body. No Google Cloud, Secret Manager or prod change.
   - Note, 2026-12-21: superseded by driver ruling 2026-12-21. Google Sheets ships OFF in the next release: `cd-backend.yml` is NOT changed and `GOOGLE_SHEETS_REDIRECT_URI` stays unset in production (the helio-env-vars skill documents it as optional and unset; the console steps are for before it is ever set). A separate ticket turns it on behind a config object.
5. HEL-504 leftovers, each verified: (a) config edits, inline pipeline roots and proposals are not rebuilt from `{spreadsheetId, tab, range}`; (b) the Edit modal shows a masked placeholder for a connector with no credential; (c) a bearer connector PATCHed to `oauth2` keeps an unused credential row; (d) no test runs `Main` to prove one shared token provider. The ones inside this ticket's UI and MCP scope are fixed; the rest are listed in the PR.
6. The MCP tool lives in helio-mcp; tests only, no deploy, no rebuild of the session's MCP client.

## Out of scope

* Backend connector read logic (HEL-504).
* Multi-tab / edge-case hardening + incremental refresh (hardening ticket).
* Google Cloud console, Secret Manager, prod, releases, helio-mcp deploy.
* Flyway migrations (none expected; V168 only with the driver's approval).

## Dependencies

* HEL-504, HEL-492, HEL-2181: all merged.
* HEL-527 (BigQuery, in flight) overlaps on the brand registry, picker and create sites.
