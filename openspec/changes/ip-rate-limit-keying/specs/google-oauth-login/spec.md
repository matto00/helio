## MODIFIED Requirements

### Requirement: The web client starts Google sign-in with a credentialed request

The system SHALL expose `POST /api/auth/google/start` as a public route (no session required; the CSRF header rule
is the existing one for non-GET routes: required when a session cookie is present). It SHALL issue a state, set the
binding cookie described below, and respond `200` with `{"authorizationUrl": "<Google consent URL>"}` and
`Cache-Control: no-store`. The web client's Google sign-in button SHALL call it with credentials and then navigate
the browser to `authorizationUrl`. If the call answers `429`, the client SHALL show
the server's message in the page's error area, SHALL NOT navigate, and the button SHALL be usable again. If the call
otherwise does not answer `2xx` with an `authorizationUrl` (any other status, including the `401` an older server answers, a network failure, or a malformed body), the client SHALL fall back to
a top-level navigation to `GET /api/auth/google`, and SHALL NOT treat that `401` as a lost session (no sign-out, no
redirect to the login page). The button SHALL not start a second request while one is in flight, and SHALL be
usable again after the page is restored from the back-forward cache. The existing
`GET /api/auth/google` redirect SHALL remain, issuing and binding its state the same way.

#### Scenario: Start returns the consent URL and sets the binding cookie

- **WHEN** `POST /api/auth/google/start` is called with the CSRF header and no credentials
- **THEN** the response is `200` with an `authorizationUrl` pointing at `https://accounts.google.com/o/oauth2/v2/auth`
  carrying the issued `state`, `Cache-Control: no-store`, and a binding cookie

#### Scenario: Start with a session cookie but without the CSRF header is refused

- **WHEN** `POST /api/auth/google/start` is called carrying a `helio_session` cookie but without the CSRF header
- **THEN** it is refused as every other non-GET route is in that case, and no state is issued

#### Scenario: An older server falls back to the redirect kickoff

- **WHEN** the Google button's start call answers `401` (an older server), any other non-2xx status except `429`, or fails on the
  network
- **THEN** the client navigates the top-level page to `GET /api/auth/google` instead of showing an error, and does
  not sign the user out or redirect to the login page

#### Scenario: The sign-in button uses the start endpoint

- **WHEN** a user clicks the Google button on the login or register page
- **THEN** the client calls `POST /api/auth/google/start` with credentials and navigates to the returned URL

#### Scenario: Start is rate limited

- **WHEN** the Google button's start call answers `429`
- **THEN** the page shows the server's message, stays where it is, and the button can be pressed again
