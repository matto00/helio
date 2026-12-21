## MODIFIED Requirements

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
