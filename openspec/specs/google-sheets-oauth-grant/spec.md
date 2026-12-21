# google-sheets-oauth-grant Specification

## Purpose
A signed-in user's read-only Google Sheets grant: consent, encrypted per-user token storage, refresh, status,
disconnect, and the guarantee that no token ever leaves the server.

## Requirements

### Requirement: Read-only consent request

The system SHALL let a signed-in user start a Google consent flow whose authorization URL requests exactly the scope
`https://www.googleapis.com/auth/spreadsheets.readonly`, with `access_type=offline`, `prompt=consent` and a PKCE S256
challenge, and SHALL answer `503` with code `GOOGLE_SHEETS_UNAVAILABLE` when the flow is not configured.

#### Scenario: Start answers a read-only consent URL
- **WHEN** a signed-in user calls `POST /api/google-sheets/oauth/start` and the flow is configured
- **THEN** the response is `200` with an `authorizationUrl` whose `scope` parameter is exactly the read-only Sheets
  scope, with `access_type=offline`, `prompt=consent`, `code_challenge_method=S256` and a fresh `state`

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
whether the user is connected, the granted scopes and timestamps; disconnect SHALL delete the grant and its tokens.

#### Scenario: Status after a grant
- **WHEN** a connected user calls `GET /api/google-sheets/oauth`
- **THEN** the body has `connected: true`, the scopes and timestamps, and no token value

#### Scenario: Disconnect
- **WHEN** a user calls `DELETE /api/google-sheets/oauth`
- **THEN** the response is `204` and the grant and both credential rows are gone
