## ADDED Requirements

### Requirement: Google Sheets create tool

helio-mcp SHALL register `create_google_sheets_data_source` taking `name`, `spreadsheetId` (an id or a Sheets URL),
`tab` and `range`. It SHALL reuse the caller's Google Sheets connector (derived brand `google_sheets`) or, when none
exists, create one named "Google Sheets" (`oauth2`, provider `google_sheets`, brand `google_sheets`, the Sheets API
base URL, no credential), then create a `rest_api` source with `parameters {spreadsheetId, tab, range}`. It SHALL
return the create envelope `{source, inferredSchema?, fetchError?}`, the same shape `create_rest_data_source` returns;
a missing Google grant SHALL add a note that the grant is made in the Helio web app. Its description SHALL state that
the source is read-only, that tokens are never returned, and that a read failure returns `fetchError` with the source
already created, SHALL state the read bounds of `SourceReadLimits` (the first 1,000 rows, at most 1,000 columns, column names of
at most 1,000 characters, at most 750,000 cells, at most 16,777,216 name characters times rows read, at most 8 column names sharing a hash code; a range over a bound is
a read-limit `fetchError`, and `rowCapNotice` says when more rows exist than are read), and SHALL fit the tool-description cap. No tool result SHALL contain a token or credential value.

#### Scenario: Creates from a URL
- **WHEN** an agent calls the tool with a Sheets URL, a tab and a range and the user has no Sheets connector
- **THEN** one "Google Sheets" connector is created, the source is created with the id extracted from the URL, and the
  envelope is returned

#### Scenario: Second call reuses the connector
- **WHEN** the tool is called again for another range
- **THEN** no second connector is created

#### Scenario: No grant
- **WHEN** the user has no Google grant
- **THEN** the result carries the created source, `fetchError`, a note pointing to the web app, and no token text

#### Scenario: Grant state comes from the status route
- **WHEN** the create answers a `fetchError`
- **THEN** the tool decides whether to add the web-app note from `GET /api/google-sheets/oauth` (`connected: false`),
  never from the `fetchError` wording

#### Scenario: Nothing secret is echoed
- **WHEN** API responses the tool reads contain a planted token-like string
- **THEN** the tool result contains neither that string nor any `credential`, `token`, `accessToken` or `refreshToken` key
