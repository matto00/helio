## ADDED Requirements

### Requirement: Reconnect from the page of a Google Sheets source

While `googleSheets` is on for the owner, the page of a source on a Google Sheets Connector SHALL offer Connect when the owner has no Google Sheets
grant, and Reconnect when the grant reads as connected but the last Preview or Refresh on that page ended in a message that tells the owner to reconnect Google
Sheets (access revoked, or an account that can't open the sheet). It SHALL offer neither after any other failure, nor while no read on the page failed. The grant's state SHALL come from the status route, never from an error's
wording, and SHALL be read again after a failed read on that page. Reconnect SHALL say that Helio keeps one Google account for all Google Sheets
sources. Starting from that page, the user SHALL return to that same page whatever the outcome, and be told the outcome. The return address SHALL be
built by the app from the source's id. An editor of a shared pipeline SHALL never be offered either action.

#### Scenario: No grant
- **WHEN** the owner opens a Google Sheets source and has no grant
- **THEN** the page says Google Sheets is not connected and offers Connect Google Sheets

#### Scenario: Back on the page
- **WHEN** the owner connects from that page and allows access
- **THEN** they are back on that source's page, told that Google Sheets is connected, and asked to preview the source

#### Scenario: Declined
- **WHEN** the owner declines at Google after starting from that page
- **THEN** they are back on that page, told that access was declined, and can try again

#### Scenario: An account that can't open the sheet
- **WHEN** the grant is connected and a preview on that page answers that the connected account can't open the sheet
- **THEN** Reconnect Google Sheets appears without reloading the page, and goes away after a preview that works

#### Scenario: Revocation found by a run
- **WHEN** a run found that access was revoked and the owner then opens the source's page
- **THEN** the page offers Connect Google Sheets

#### Scenario: Reconnecting would not help
- **WHEN** a preview fails because of the tab or range, a deleted sheet, two header cells with the same name, or because Google Sheets is unavailable
- **THEN** the message is shown and Reconnect is not offered

### Requirement: Disconnect Google Sheets in Settings

A user with a Google Sheets grant SHALL be able to disconnect it in Settings > Connected accounts whether or not `googleSheets` is on. The row SHALL
say, before the button is pressed, that existing Google Sheets sources stay but cannot be read until Google Sheets is connected again, that saved rows
stay, and, while the flag is off, that connecting again is not possible until it is on. Disconnect SHALL ask for a confirmation. Each provider SHALL
have its own row; a user without any grant SHALL see no such section, and a status that could not be read SHALL be said in that provider's row with Retry.

#### Scenario: Disconnect while the flag is off
- **WHEN** a connected user whose flag is off confirms Disconnect in Settings
- **THEN** the grant and both credentials are deleted and the row says Google Sheets is disconnected

#### Scenario: Two providers
- **WHEN** a user has both a Twitch and a Google Sheets grant
- **THEN** the section has one row for each, and disconnecting one leaves the other

#### Scenario: Never connected
- **WHEN** a user without any grant opens Settings
- **THEN** no Connected accounts section is shown

### Requirement: Google Sheets grant status while the flag is off

`GET /api/google-sheets/oauth` SHALL answer the caller's own grant status whether or not `googleSheets` is on, without calling Google and without a token
in the answer. While the flag is off the answer SHALL hold only `connected`. A signed-out request SHALL be `401`; a personal access token SHALL get the
answer of its own user.

#### Scenario: Flag off, connected
- **WHEN** the flag is off for a connected user and the app asks for the status
- **THEN** the answer is `200` with exactly `{"connected": true}`, and Google receives nothing

#### Scenario: Flag off, another user's grant
- **WHEN** the flag is off, one user is connected and another asks for the status
- **THEN** the other user's answer is `connected: false`

## MODIFIED Requirements

### Requirement: Read-only consent request

The system SHALL let a signed-in user start a Google consent flow whose authorization URL requests exactly the scope
`https://www.googleapis.com/auth/spreadsheets.readonly`, with `access_type=offline`, `prompt=select_account consent`
(so the user chooses the Google account every time) and a PKCE S256
challenge, and SHALL answer `503` with code `GOOGLE_SHEETS_UNAVAILABLE` when the flow is not configured.

#### Scenario: Start answers a read-only consent URL
- **WHEN** a signed-in user calls `POST /api/google-sheets/oauth/start` and the flow is configured
- **THEN** the response is `200` with an `authorizationUrl` whose `scope` parameter is exactly the read-only Sheets
  scope, with `access_type=offline`, `prompt=select_account consent`, `code_challenge_method=S256` and a fresh `state`

#### Scenario: Start without a session
- **WHEN** the start route is called with no session
- **THEN** the response is `401` and no state is issued

#### Scenario: Not configured
- **WHEN** `GOOGLE_SHEETS_REDIRECT_URI` or the app origin is not set
- **THEN** start answers `503` with code `GOOGLE_SHEETS_UNAVAILABLE` and the backend still boots

### Requirement: Tokens never on the wire

No response, response header or log line SHALL contain an access or refresh token. The status route SHALL answer only
whether the user is connected and, while `googleSheets` is on, the granted scopes and timestamps; disconnect SHALL delete
the grant and its tokens.

#### Scenario: Status after a grant
- **WHEN** a connected user with the flag on calls `GET /api/google-sheets/oauth`
- **THEN** the body has `connected: true`, the scopes and timestamps, and no token value

#### Scenario: Disconnect
- **WHEN** a user calls `DELETE /api/google-sheets/oauth`
- **THEN** the response is `204` and the grant and both credential rows are gone
