# google-sheets-feature-flag Specification

## Purpose
Google Sheets behind its feature flag: off for every tier until the owner turns it on, with its routes and reads refused
while off, existing data kept, its tile hidden, and helio-mcp given the same refusal.

## Requirements

### Requirement: Sheets ships off
The Google Sheets flag (`googleSheets`) SHALL be off for every tier in the config object.

#### Scenario: Default
- **WHEN** the backend starts with no `HELIO_FEATURE_FLAGS`
- **THEN** `googleSheets` resolves off for free, beta and owner

### Requirement: Sheets routes refused while off
While `googleSheets` is off for the acting user, the backend SHALL answer `403` with
`{message, code: "FEATURE_OFF"}` to: starting the Google Sheets grant, creating or updating a
connector whose config uses the `google_sheets` brand or OAuth provider, creating a source on such a connector, editing
the config of a source on such a connector through `PATCH /api/data-sources/:id`, and inferring a schema, testing a
connection or analyzing a pipeline proposal with a client-supplied config on such a connector. A refused request SHALL
write nothing, SHALL NOT derive a request and SHALL NOT call Google. The grant callback SHALL consume no state and, when
the app address is set, redirect to the app with `googleSheets=unavailable` (with no app address it answers
`503 GOOGLE_SHEETS_UNAVAILABLE`, as today). Reading the caller's own grant status, disconnecting the grant, renaming a
Sheets source, and deleting a Sheets connector or source SHALL keep working.

#### Scenario: Start refused
- **WHEN** a signed-in user with the flag off calls `POST /api/google-sheets/oauth/start`
- **THEN** the response is `403` with code `FEATURE_OFF` and no state is issued

#### Scenario: Connector create refused
- **WHEN** a user with the flag off creates a connector with `oauthProvider: "google_sheets"`
- **THEN** the response is `403` with code `FEATURE_OFF` and no connector is stored

#### Scenario: Source config edit refused
- **WHEN** a user with the flag off patches the config of their source on a Sheets connector, even with invalid parameters
- **THEN** the response is `403` with code `FEATURE_OFF`, and the stored config, schema and `updated_at` are unchanged

#### Scenario: Infer refused
- **WHEN** a user with the flag off posts `POST /api/sources/infer` with a config on their Sheets connector
- **THEN** the response is `403` with code `FEATURE_OFF` and no request reaches Google

#### Scenario: Disconnect still works
- **WHEN** a user with the flag off and a stored grant calls `GET` and then `DELETE /api/google-sheets/oauth`
- **THEN** the status is `200` with `connected: true`, the delete is `204` and the grant is removed

### Requirement: Sheets reads refused by the owner's tier, data kept
Every read of a Google Sheets connector (source creation, preview, manual refresh, scheduled run, a grantee's refresh of
a shared source) SHALL be decided by the tier of the connector's owner. While the flag is off for that owner the read
SHALL fail with the message "Google Sheets is turned off for this account. The source and its data are kept." and
SHALL NOT call Google. The source, its stored rows and anything built on them SHALL be kept and stay readable.

#### Scenario: Scheduled run while off
- **WHEN** a scheduled run refreshes a Sheets source whose owner has the flag off
- **THEN** the run fails with the turned-off message, no request reaches Google, and the source's stored rows are
  unchanged

#### Scenario: Grantee refresh decided by the owner
- **WHEN** a beta user with the flag on refreshes a Sheets source shared by a free owner with the flag off
- **THEN** the refresh fails with the turned-off message

### Requirement: Sheets tile hidden while off
While `googleSheets` is off for the signed-in user, the Add source picker SHALL NOT show a Google Sheets tile at any
point, including before the brand list loads, and the Sheets form, grant panel and grant-return handling SHALL NOT
render.

#### Scenario: Picker with Sheets off
- **WHEN** a user with the flag off opens Add source
- **THEN** no Google Sheets tile is shown, before or after the brand list loads

#### Scenario: Stored Sheets connector not offered under another tile
- **WHEN** a user with the flag off and a stored Google Sheets connector opens the REST API source form
- **THEN** the stored Sheets connector is not offered in its connector list, and it still shows on the Connectors page

### Requirement: MCP gets the same refusal
The helio-mcp Sheets create tool SHALL report the backend's `FEATURE_OFF` refusal message to the agent as the tool's
error, and SHALL NOT retry or work around it.

#### Scenario: Agent creates a Sheets source while off
- **WHEN** an agent calls `create_google_sheets_data_source` for a user with the flag off
- **THEN** the tool result is an error carrying the backend's refusal message and no connector or source is created

### Requirement: Production deploy sets the redirect URI
Both production backend deploy paths (the CD workflow and the manual deploy script) SHALL set
`GOOGLE_SHEETS_REDIRECT_URI` so turning Sheets on later needs only the flag.
With that variable set and the flag off, Google Sheets SHALL stay unreachable in production.

#### Scenario: Prod with the variable and the flag off
- **WHEN** the backend runs with `GOOGLE_SHEETS_REDIRECT_URI` set and `googleSheets` off for every tier
- **THEN** start answers `403 FEATURE_OFF`, `/me` answers `googleSheets: false`, and the brand list has no Sheets brand
