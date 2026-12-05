## MODIFIED Requirements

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

## ADDED Requirements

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
