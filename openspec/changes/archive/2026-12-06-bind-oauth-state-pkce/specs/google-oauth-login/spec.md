## ADDED Requirements

### Requirement: The web client starts Google sign-in with a credentialed request

The system SHALL expose `POST /api/auth/google/start` as a public route (no session required; the CSRF header rule
is the existing one for non-GET routes: required when a session cookie is present). It SHALL issue a state, set the
binding cookie described below, and respond `200` with `{"authorizationUrl": "<Google consent URL>"}` and
`Cache-Control: no-store`. The web client's Google sign-in button SHALL call it with credentials and then navigate
the browser to `authorizationUrl`. If the call does not answer `2xx` with an `authorizationUrl` (any other status,
including the `401` an older server answers, a network failure, or a malformed body), the client SHALL fall back to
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

- **WHEN** the Google button's start call answers `401` (an older server), any other non-2xx status, or fails on the
  network
- **THEN** the client navigates the top-level page to `GET /api/auth/google` instead of showing an error, and does
  not sign the user out or redirect to the login page

#### Scenario: The sign-in button uses the start endpoint

- **WHEN** a user clicks the Google button on the login or register page
- **THEN** the client calls `POST /api/auth/google/start` with credentials and navigates to the returned URL

### Requirement: Google OAuth state is bound to the initiating browser

When `POST /api/auth/google/start` or `GET /api/auth/google` issues a state, the system SHALL also set a binding
cookie on that response.
The cookie SHALL hold a fresh random value of at least 128 bits, SHALL be `HttpOnly`, SHALL have a lifetime of
300 seconds (the state lifetime), and SHALL take its `Secure` and `SameSite` attributes from the same
configuration as the session cookie (`Secure; SameSite=None` when `COOKIE_SECURE=true`, else `SameSite=Lax`).
The system SHALL store only a one-way hash of the binding value, never the value itself. The callback SHALL
accept a state only when the request carries a binding cookie whose hash matches the one stored with that state;
otherwise it SHALL respond `400` with `Invalid or missing OAuth state parameter` and SHALL NOT exchange the
authorization code. A rejected binding SHALL NOT consume the state. Every callback response the callback route
completes itself (success, MFA-required, every 400, 403, 409, 502 and its own 500) SHALL clear the binding cookie;
an unexpected exception answered by the server's top-level error handler is exempt, and that cookie expires with
the state.

#### Scenario: Callback from the initiating browser succeeds

- **WHEN** a browser calls `POST /api/auth/google/start`, then calls the callback with the issued state, a valid
  code and the binding cookie it received
- **THEN** the code is exchanged and the sign-in completes exactly as before

#### Scenario: Callback from a different browser is refused

- **WHEN** the callback is called with a valid, unexpired state and a valid code but no binding cookie, or a binding
  cookie from a different start (or legacy kickoff) call
- **THEN** the system responds `400` with `Invalid or missing OAuth state parameter`, makes no token exchange, sets
  no session cookie, and the state remains usable by the browser that started the flow

#### Scenario: Binding cookie attributes in production configuration

- **WHEN** `COOKIE_SECURE=true` and `POST /api/auth/google/start` (or the legacy `GET /api/auth/google`) is called
- **THEN** the binding cookie is set with `HttpOnly`, `Secure`, `SameSite=None`, `Path=/api/auth/google` and a
  300-second lifetime, so it is sent on the SPA's cross-site credentialed callback request

#### Scenario: Callback clears the binding cookie

- **WHEN** the callback route answers with success, MFA-required, a 400, a 403/409 refusal, a 502 or its own 500
- **THEN** the response expires the binding cookie with the same Path, Secure and SameSite attributes it was set with

### Requirement: Google OAuth uses PKCE S256

For each issued state the system SHALL generate a fresh PKCE `code_verifier` (43 to 128 unreserved characters,
from at least 256 bits of randomness), store it with the state, and include
`code_challenge=BASE64URL(SHA-256(code_verifier))` and `code_challenge_method=S256` in the Google consent URL (the
start response's `authorizationUrl` and the legacy redirect's `Location`).
The authorization-code exchange SHALL send that state's `code_verifier`. A state with no stored verifier SHALL be
rejected like an unknown state.

#### Scenario: Consent redirect carries an S256 challenge

- **WHEN** `POST /api/auth/google/start` or `GET /api/auth/google` is called
- **THEN** the consent URL carries `code_challenge_method=S256` and a `code_challenge` equal to the unpadded
  base64url SHA-256 of the verifier stored for that state

#### Scenario: Token exchange sends the verifier

- **WHEN** a bound callback is accepted
- **THEN** the token request carries `code_verifier` equal to the verifier stored for that state
