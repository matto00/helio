# google-oauth-login Specification

## Purpose
Google OAuth2 login flow: consent redirect, callback code exchange, and user upsert/session issuance.

## Requirements

### Requirement: Google OAuth consent redirect
The system SHALL expose `GET /api/auth/google` as a public route that redirects the browser to the Google OAuth2 consent screen. The redirect URL SHALL include `client_id`, `redirect_uri`, `response_type=code`, and `scope=openid email profile` query parameters. This route SHALL NOT require an `Authorization` header.

#### Scenario: Redirect to Google consent screen
- **WHEN** a `GET /api/auth/google` request is made without any credentials
- **THEN** the system responds with `302 Found` and a `Location` header pointing to `https://accounts.google.com/o/oauth2/v2/auth` with `response_type=code`, `scope=openid email profile`, `client_id`, and `redirect_uri` query parameters

### Requirement: Google OAuth callback — successful login
The system SHALL expose `GET /api/auth/google/callback` as a public route that handles the
authorization code returned by Google. On receiving a valid `code` query parameter the system SHALL
exchange it for an access token using Google's token endpoint and fetch the user profile from Google's
userinfo endpoint (including its `email_verified` flag; only boolean `true` or the string `"true"` count
as verified). A profile with no email, or whose `email_verified` is absent or not `true`, SHALL be
refused per the "Google OAuth callback — refused sign-ins" requirement before any user record is read
for update, created or changed. For a verified profile the system SHALL trim and lowercase the email,
upsert the user record (creating on first login, matching by `google_id` on subsequent logins), and
assign or promote the user's tier per the owner-email allowlist (a newly created user gets `owner` on a
match, else `free`; a returning user with a matching email whose stored tier is not already `owner` is
promoted and the promotion persisted; no user is ever demoted). For an account without MFA enabled it
SHALL then create a new `user_sessions` row, set the session as an `HttpOnly` cookie (`helio_session`)
via `Set-Cookie`, and return `200 OK` with `{ expiresAt, user }` — the response body SHALL NOT include
the session token. For an account with MFA enabled it SHALL NOT create a session or set a cookie, and
SHALL instead return `200 OK` with `{ mfaRequired: true, challengeToken }` per the `mfa-login-gate`
capability. The user object SHALL include `tier`.

#### Scenario: New user first-time Google login
- **WHEN** `GET /api/auth/google/callback?code=<valid-code>` is received with a verified profile, and no
  user with the returned `google_id` or the returned email exists
- **THEN** the system creates a new user record with `google_id` and `avatar_url` populated and tier
  assigned per the allowlist, creates a session, sets a `Set-Cookie: helio_session=...; HttpOnly; ...`
  header, and returns `200 OK` with `{ expiresAt, user: { id, email, displayName, avatarUrl, tier,
  createdAt } }`
- **AND** the response body does not contain a `token` field

#### Scenario: Unverified allowlisted email is not granted owner
- **WHEN** the Google profile's email is on the owner allowlist and `email_verified` is `false` or
  absent
- **THEN** the sign-in is refused with `403` and `code: "GOOGLE_EMAIL_UNVERIFIED"`, no user is created
  or promoted, and no existing user's tier changes

#### Scenario: Returning user Google login
- **WHEN** `GET /api/auth/google/callback?code=<valid-code>` is received with a verified profile and a
  user with the returned `google_id` already exists and does not have MFA enabled
- **THEN** the system applies the owner-email allowlist promotion, creates a new session for the
  existing user, sets the `helio_session` cookie, and returns `200 OK` with `{ expiresAt, user: { id,
  email, displayName, avatarUrl, tier, createdAt } }`
- **AND** no duplicate user record is created

#### Scenario: Returning user with MFA enabled
- **WHEN** `GET /api/auth/google/callback?code=<valid-code>` is received with a verified profile for a
  user with MFA enabled
- **THEN** the system returns `200 OK` with `{ mfaRequired: true, challengeToken }`, no `Set-Cookie`
  header, and no `user` object

#### Scenario: Google profile includes avatar URL
- **WHEN** Google's verified userinfo response contains a `picture` field
- **THEN** the user record's `avatar_url` is set to that value and returned in the `user` object as
  `avatarUrl`

### Requirement: Google OAuth callback — user denied access
The system SHALL handle the case where the user denies the OAuth consent screen. Google redirects back to the callback URL with an `error=access_denied` query parameter instead of `code`. The system SHALL return `400 Bad Request` with `{ "error": "OAuth access denied" }`.

#### Scenario: User denies consent
- **WHEN** `GET /api/auth/google/callback?error=access_denied` is received
- **THEN** the system returns `400 Bad Request` with `{ "error": "OAuth access denied" }`

#### Scenario: Other OAuth error parameter
- **WHEN** `GET /api/auth/google/callback?error=<any-error-value>` is received
- **THEN** the system returns `400 Bad Request` with `{ "error": "OAuth error: <error-value>" }`

### Requirement: Google OAuth callback — invalid or expired code
If the authorization code exchange with Google fails (e.g., the code has expired or is invalid), the system SHALL return `502 Bad Gateway` with `{ "error": "Failed to exchange authorization code" }`.

#### Scenario: Expired authorization code
- **WHEN** `GET /api/auth/google/callback?code=<expired-or-invalid-code>` is received and Google's token endpoint returns an error
- **THEN** the system returns `502 Bad Gateway` with `{ "error": "Failed to exchange authorization code" }`

### Requirement: User record stores Google identity fields
The `users` table SHALL include a `google_id` column (TEXT, nullable, unique among non-null values) and an `avatar_url` column (TEXT, nullable). These SHALL be populated from the Google profile on first login and updated on subsequent logins if changed.

#### Scenario: google_id uniqueness
- **WHEN** two concurrent or sequential login attempts for the same Google account occur
- **THEN** only one user record exists for that `google_id` after both complete

#### Scenario: avatar_url updated on login
- **WHEN** a returning Google user logs in and their Google profile picture URL has changed
- **THEN** the stored `avatar_url` is updated to the new value

### Requirement: Google OAuth routes are public
`GET /api/auth/google` and `GET /api/auth/google/callback` SHALL NOT require an `Authorization: Bearer` token. They SHALL be treated as public routes alongside `POST /api/auth/register` and `POST /api/auth/login`.

#### Scenario: Google routes accessible without token
- **WHEN** a request is made to `GET /api/auth/google` or `GET /api/auth/google/callback` without an `Authorization` header
- **THEN** the request is processed normally (not rejected with 401)

### Requirement: Google OAuth configuration
The system SHALL read `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, and `GOOGLE_REDIRECT_URI` from environment variables (via `.env`). If any of these are missing or empty at startup, the system SHALL fail to start with a clear configuration error.

#### Scenario: Missing Google credentials at startup
- **WHEN** the server starts without `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, or `GOOGLE_REDIRECT_URI` defined
- **THEN** the application fails to start and logs a descriptive error message naming the missing variable(s)

### Requirement: Google OAuth callback — unexpected internal failure

The system SHALL return a generic `500 Internal Server Error` body when the OAuth callback fails unexpectedly. When the failure is not a denied consent, an invalid CSRF state, a missing code, or a recognized upstream token/userinfo error (i.e. an unexpected internal exception), the system SHALL respond with `{ "error": "Internal server error" }` and SHALL NOT include the raw exception message or any internal detail in the client response. The full exception, including its stack trace, SHALL be logged server-side for diagnosis.

#### Scenario: Unexpected exception during code exchange

- **WHEN** `GET /api/auth/google/callback?code=<code>` is received with a valid CSRF
  state and processing throws an unexpected exception that is not a recognized upstream
  OAuth error
- **THEN** the system returns `500 Internal Server Error` with
  `{ "error": "Internal server error" }`
- **AND** the response body contains no raw exception message or internal detail
- **AND** the full exception and stack trace are logged server-side

### Requirement: Google OAuth CSRF state round trip is process-independent

The system SHALL issue a CSRF state value on `GET /api/auth/google`, include it as the `state` query
parameter on the redirect to Google's consent screen, and require a matching, unconsumed, unexpired
state on `GET /api/auth/google/callback`. The round trip SHALL succeed when the consent redirect and
the callback are served by **different processes**, and when the process that issued the state has
terminated before the callback arrives.

The system SHALL reject a callback whose `state` parameter is missing, was never issued, has expired,
or has already been consumed, with `400 Bad Request` and `{ "message": "Invalid or missing OAuth state
parameter" }`. This rejection SHALL occur before the authorization code is exchanged with Google.

*Correction, recorded deliberately (evaluation-1.md CR3, escalated to this spec file on review):*
this requirement originally read `{ "error": ... }` in every occurrence below. That was wrong when
written, not a regression from this change — `ErrorResponse` (`ResourceProtocol.scala`) has
serialized its single field as `message`, never `error`, since long before this ticket existed
(HEL-236, predates this change by hundreds of commits). The route code was always correct; only
this planning artifact was wrong. Verified live against the running server during delivery
(`GoogleOAuthRoutesSpec`'s route-level tests assert the exact body with `shouldBe`).

#### Scenario: Consent redirect issues a state parameter

- **WHEN** a `GET /api/auth/google` request is made
- **THEN** the system responds with `302 Found` whose `Location` includes a non-empty `state` query
  parameter
- **AND** that state validates successfully on a subsequent callback

#### Scenario: Callback served by a different process than the initiation succeeds

- **WHEN** a state is issued by one serving process
- **AND** `GET /api/auth/google/callback?code=<valid-code>&state=<that-state>` is handled by a
  different serving process that shares no in-memory state with the issuing process
- **THEN** the state check passes and the callback proceeds to the authorization code exchange

#### Scenario: Missing state is rejected

- **WHEN** `GET /api/auth/google/callback?code=<valid-code>` is received with no `state` parameter
- **THEN** the system returns `400 Bad Request` with `{ "message": "Invalid or missing OAuth state parameter" }`
- **AND** no authorization code exchange with Google is attempted

#### Scenario: Forged state is rejected

- **WHEN** `GET /api/auth/google/callback?code=<valid-code>&state=<never-issued-value>` is received
- **THEN** the system returns `400 Bad Request` with `{ "message": "Invalid or missing OAuth state parameter" }`
- **AND** no authorization code exchange with Google is attempted

#### Scenario: Expired state is rejected

- **WHEN** `GET /api/auth/google/callback?code=<valid-code>&state=<state issued more than 300 seconds earlier>`
  is received
- **THEN** the system returns `400 Bad Request` with `{ "message": "Invalid or missing OAuth state parameter" }`

#### Scenario: Replayed state is rejected

- **WHEN** a callback has already completed successfully using a given state
- **AND** a second callback presents the same state value
- **THEN** the second request returns `400 Bad Request` with
  `{ "message": "Invalid or missing OAuth state parameter" }`

### Requirement: Google OAuth callback — refused sign-ins
The system SHALL refuse a Google sign-in, and SHALL NOT create a user, change any user record, create a
session or set a cookie, in each case below. The refusal body SHALL be `{ "message": <human-readable
sentence>, "code": <code> }` per `schemas/auth/auth-error-response.schema.json`, and SHALL NOT contain
any token, the Google `sub`, or exception text. No refusal SHALL surface as `500`.

- No email, or `email_verified` absent or not `true` (for a new OR a returning `google_id`):
  `403 Forbidden`, `code: "GOOGLE_EMAIL_UNVERIFIED"`. No synthetic placeholder email is ever created.
- A verified email that already belongs to a user whose `google_id` is null (a password account):
  `409 Conflict`, `code: "EMAIL_REGISTERED_WITH_PASSWORD"`, a message telling the user to sign in with
  their email and password. The accounts are never linked.
- A verified email that already belongs to a user with a different non-null `google_id`: `409 Conflict`,
  `code: "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"`, a message telling the user to sign in with the Google
  account they used before (never one telling them to use a password). Never linked.

#### Scenario: Unverified email on a new Google sign-in is refused
- **WHEN** the callback's Google profile has `email_verified: false` and no user has that `google_id`
- **THEN** the system returns `403` with `code: "GOOGLE_EMAIL_UNVERIFIED"`
- **AND** no `users` row exists for that email or `google_id` afterwards, and no `Set-Cookie` header is sent

#### Scenario: Absent email_verified is refused
- **WHEN** the Google profile has an email but no `email_verified` field
- **THEN** the system returns `403` with `code: "GOOGLE_EMAIL_UNVERIFIED"` and creates nothing

#### Scenario: Profile without email is refused
- **WHEN** the Google profile has no `email`
- **THEN** the system returns `403` with `code: "GOOGLE_EMAIL_UNVERIFIED"` and no `google:<sub>@helio.invalid`
  user is created

#### Scenario: Returning Google user with an unverified email is refused
- **WHEN** a user with the profile's `google_id` exists and the profile's `email_verified` is not `true`
- **THEN** the system returns `403` with `code: "GOOGLE_EMAIL_UNVERIFIED"`, issues no session, and leaves
  that user's `avatar_url` and `tier` unchanged

#### Scenario: Google sign-in meets an existing password account
- **WHEN** the verified profile's email (in any letter case) belongs to an existing user whose
  `google_id` is null (a password account)
- **THEN** the system returns `409` with `code: "EMAIL_REGISTERED_WITH_PASSWORD"`
- **AND** the existing user's `google_id`, `password_hash`, `avatar_url` and `tier` are unchanged, no second
  `users` row exists, and no session is created

#### Scenario: Google sign-in meets an account held by a different Google identity
- **WHEN** the verified profile's email (in any letter case) belongs to an existing user whose `google_id`
  is a different non-null value
- **THEN** the system returns `409` with `code: "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"`
- **AND** the existing user is unchanged, no second `users` row exists, and no session is created

#### Scenario: A concurrent insert race does not surface as 500
- **WHEN** a verified new-user Google sign-in's insert hits the email or `google_id` unique index because a
  concurrent request created the row first
- **THEN** the system re-resolves the user and either completes as a returning-user sign-in (same
  `google_id`) or returns the 409 code matching the account found (password or other Google), never `500`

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
