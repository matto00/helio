# google-sheets-oauth-grant Specification

## Purpose
A signed-in user's read-only Google Sheets grant: consent, encrypted per-user token storage, refresh, status,
disconnect, and the guarantee that no token ever leaves the server.

## Requirements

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

### Requirement: User-bound callback

The callback SHALL consume a state only for the signed-in user who started it, once, before its expiry, and before
any call to Google; it SHALL store tokens only when Google granted the read-only scope, granted no scope outside the
allowed set, and returned a refresh token; and it SHALL redirect to the app's `/home` route on the app origin with a
status code (`/home?googleSheets=<status>`), never a token. The target SHALL be a path the single-page app serves, so
the status survives the landing; `/` is the static landing page and drops the query.

#### Scenario: Successful grant
- **WHEN** the user who started the flow returns with a valid state and code, and Google grants the read-only scope
  with a refresh token
- **THEN** the tokens are stored encrypted for that user and the response is a `302` to `<app origin>/home` with
  `googleSheets=connected`

#### Scenario: State from another user
- **WHEN** a callback carries a state issued to a different user
- **THEN** nothing is exchanged or stored and the response redirects with `googleSheets=invalid_state`

#### Scenario: Callback without a valid session
- **WHEN** the callback request carries no session cookie, or a session cookie that no longer resolves to a user
- **THEN** the response is a `302` to the app with `googleSheets=signed_out`, no state is consumed and Google is not
  called; a JSON `401` is never answered on this route

#### Scenario: Start from a personal access token
- **WHEN** the start route is called with a personal access token instead of a session
- **THEN** the response is `403` and no state is issued

#### Scenario: Replayed or expired state
- **WHEN** a state is used a second time or after its expiry
- **THEN** the callback redirects with `googleSheets=invalid_state` and Google is not called

#### Scenario: Read-only scope not granted
- **WHEN** Google's token response lacks the read-only scope or includes a scope outside the allowed set
- **THEN** nothing is stored and the callback redirects with `googleSheets=scope_not_granted`

#### Scenario: Login flow unchanged
- **WHEN** a user signs in with Google after this change
- **THEN** the login consent URL still requests `openid email profile` and login behaves exactly as before

#### Scenario: The status survives the landing
- **WHEN** a signed-in browser follows the callback's redirect
- **THEN** the single-page app loads at `/home` with the `googleSheets` parameter still in the URL

### Requirement: Token refresh helper

The system SHALL provide an access token for a connected user, refreshing it with the stored refresh token when the
stored access token expires within 60 seconds, and SHALL report a revoked grant as reauthorization required.

#### Scenario: Valid stored token
- **WHEN** the stored access token expires more than 60 seconds from now
- **THEN** it is returned without calling Google

#### Scenario: Expired token is refreshed
- **WHEN** the stored access token has expired
- **THEN** the helper exchanges the refresh token at Google, stores the new access token and expiry, and returns it

#### Scenario: Revoked grant
- **WHEN** Google answers `invalid_grant` to a refresh
- **THEN** the grant is removed and the helper returns reauthorization required

### Requirement: Owner-only token storage

Grant rows and grant states SHALL be readable and writable only by their owning user under row-level security that is
enabled and forced, and tokens SHALL be stored only as envelope-encrypted `connector_credentials` rows.

#### Scenario: Concurrent token replacement leaves no orphan
- **WHEN** two refreshes, or a refresh and a re-grant, store tokens for the same user at the same time
- **THEN** the only Google Sheets credential rows that user has are the ones the grant row references, and after a
  disconnect there are none

#### Scenario: Another user cannot see a grant
- **WHEN** user B queries the grant tables under a non-bypass role
- **THEN** user A's rows are invisible and an insert with user A's id is refused

### Requirement: Tokens never on the wire

No response, response header or log line SHALL contain an access or refresh token. The status route SHALL answer only
whether the user is connected and, while `googleSheets` is on, the granted scopes and timestamps; disconnect SHALL delete
the grant and its tokens, whatever the state of the flag or of Google.

#### Scenario: Status after a grant
- **WHEN** a connected user with the flag on calls `GET /api/google-sheets/oauth`
- **THEN** the body has `connected: true`, the scopes and timestamps, and no token value

#### Scenario: Disconnect
- **WHEN** a user calls `DELETE /api/google-sheets/oauth`
- **THEN** the response is `204`, or the `200` of an unconfirmed end at Google, and the grant and both credential rows are gone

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
stay, and, while the flag is off, that connecting again is not possible until it is on. Disconnect SHALL ask for a confirmation. It SHALL also say, beside the
button there and in Add source, that other Helio accounts that use the same Google account lose access to Google Sheets too and must reconnect. When
Google did not confirm that the access ended, the user SHALL be told so after the disconnect, in both places, with where to remove Helio at Google.
Each provider SHALL
have its own row; a user without any grant SHALL see no such section, and a status that could not be read SHALL be said in that provider's row with Retry.

#### Scenario: Disconnect while the flag is off
- **WHEN** a connected user whose flag is off confirms Disconnect in Settings
- **THEN** the grant and both credentials are deleted and the row says Google Sheets is disconnected

#### Scenario: Google does not confirm
- **WHEN** a user disconnects in Settings or in Add source and Google can't be reached
- **THEN** Google Sheets is disconnected in Helio, and the text says that Google did not confirm the end of the access and that the user can remove
  Helio in their Google Account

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

### Requirement: Disconnect ends the access at Google

`DELETE /api/google-sheets/oauth` SHALL delete Helio's own copy of the grant and its tokens first, and SHALL then ask Google to revoke the refresh
token of the grant it deleted. It SHALL answer `204` when Google confirmed, when Google says the token is no longer valid, and when there was no grant
(Google is then not asked). In every other case, a token that can't be read included, it SHALL answer `200` with `{"endedAtGoogle": false}`. It SHALL
wait for Google at most 5 seconds, and nothing Google does or fails to do SHALL keep Helio's copy or make the request fail. The token SHALL travel in
the request body only, and neither it nor Google's reply SHALL reach an answer or a log line. A reconnect SHALL NOT revoke the grant it replaces.

#### Scenario: Google confirms
- **WHEN** a connected user disconnects and Google answers `200`
- **THEN** the answer is `204`, the rows are gone and Google was asked once, with the refresh token of that grant

#### Scenario: Google is down or slow
- **WHEN** Google refuses the connection, answers an error, or does not finish answering within 5 seconds
- **THEN** the rows are gone, and the answer is `200` with `endedAtGoogle` false

#### Scenario: Already removed at Google
- **WHEN** Google answers that the token is invalid
- **THEN** the answer is `204`

#### Scenario: Another Helio account with the same Google account
- **WHEN** Google ended the access of a second Helio account together with the first one's
- **THEN** that account's next read ends in the message that its source's owner can reconnect Google Sheets

#### Scenario: Replaced while disconnecting
- **WHEN** another request replaces the grant while the disconnect is running
- **THEN** no grant is left, and the token sent to Google is the one of the grant that was deleted, or the answer says that Google did not confirm
