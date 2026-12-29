## MODIFIED Requirements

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
