# email-password-auth Specification

## Purpose
Email/password registration, login, and logout, with bcrypt-hashed credentials and session issuance.

## Requirements

### Requirement: User registration
The system SHALL expose `POST /api/auth/register` that accepts `email`, `password`, and optional
`displayName`. The email SHALL be trimmed and lowercased before validation, lookup and storage. On
success it SHALL create a user record with the password stored as a bcrypt hash (cost factor ≥ 12),
assign the user `tier = free` (registration never assigns `owner`, even for an allowlisted email),
create a session, set the session as an `HttpOnly` cookie (`helio_session`) via `Set-Cookie`, and
return `201 Created` with `{ expiresAt, user }` — the response body SHALL NOT include the session
token. The response SHALL NOT include the password hash. The user object SHALL include `avatarUrl`
(which will be `null` for email/password registrations) and `tier`. When the email already belongs to
an account created through Google sign-in (it has a `google_id`), registration SHALL be refused with
`409 Conflict` and `{ "message": <sentence telling the user to continue with Google>, "code":
"EMAIL_REGISTERED_WITH_GOOGLE" }` per `schemas/auth/auth-error-response.schema.json`; the accounts are
never linked and the existing record is unchanged.

#### Scenario: Successful registration
- **WHEN** a `POST /api/auth/register` request is made with a valid email and a password of at least
  8 characters
- **THEN** the system returns `201 Created` with `{ expiresAt, user: { id, email, displayName,
  avatarUrl, tier, createdAt } }` and a `Set-Cookie: helio_session=...; HttpOnly; ...` header
- **AND** the response body does not contain a `token` field
- **AND** the password is stored as a bcrypt hash, never in plaintext
- **AND** `avatarUrl` is `null`
- **AND** `tier` is `free`, whether or not the email is on the owner allowlist

#### Scenario: Duplicate email registration
- **WHEN** a `POST /api/auth/register` request is made with an email that already belongs to a password
  account, in any letter case or with surrounding whitespace
- **THEN** the system returns `409 Conflict` with `{ "message": "email already registered" }`

#### Scenario: Registration for an email held by a Google account
- **WHEN** a `POST /api/auth/register` request is made with an email (in any letter case) that belongs
  to a user with a `google_id`
- **THEN** the system returns `409 Conflict` with `code: "EMAIL_REGISTERED_WITH_GOOGLE"` and a message
  telling the user to continue with Google
- **AND** that user's record (including `password_hash`, still null) is unchanged and no session is created

#### Scenario: Invalid email format
- **WHEN** a `POST /api/auth/register` request is made with a malformed email address
- **THEN** the system returns `400 Bad Request` with a descriptive error message

#### Scenario: Password too short
- **WHEN** a `POST /api/auth/register` request is made with a password shorter than 8 characters
- **THEN** the system returns `400 Bad Request` with a descriptive error message

#### Scenario: Missing required fields
- **WHEN** a `POST /api/auth/register` request is made with `email` or `password` absent
- **THEN** the system returns `400 Bad Request` with a descriptive error message

### Requirement: User login
The system SHALL expose `POST /api/auth/login` that accepts `email` and `password`. The email SHALL be
trimmed and lowercased before lookup. On success it SHALL verify credentials; it SHALL NOT change the
account's tier (password login never promotes to `owner`). For an account without MFA enabled it
SHALL then create a new session, set the session as an `HttpOnly` cookie (`helio_session`) via
`Set-Cookie`, and return `200 OK` with `{ expiresAt, user }` — the response body SHALL NOT include the
session token. For an account with MFA enabled it SHALL NOT create a session or set a cookie, and
SHALL instead return `200 OK` with `{ mfaRequired: true, challengeToken }` per the `mfa-login-gate`
capability. Failed login attempts SHALL return `401 Unauthorized` with a generic message that does not
distinguish between unknown email and wrong password (no user enumeration). The user object SHALL
include `avatarUrl` and `tier`.

#### Scenario: Successful login
- **WHEN** a `POST /api/auth/login` request is made with a valid email and correct password for an
  account without MFA enabled
- **THEN** the system returns `200 OK` with `{ expiresAt, user: { id, email, displayName, avatarUrl,
  tier, createdAt } }` and a `Set-Cookie: helio_session=...; HttpOnly; ...` header
- **AND** the response body does not contain a `token` field

#### Scenario: Login email is case-insensitive
- **WHEN** a `POST /api/auth/login` request is made with a differently-cased form of a registered
  email and the correct password
- **THEN** the login succeeds for that account

#### Scenario: Successful primary auth with MFA enabled
- **WHEN** a `POST /api/auth/login` request is made with valid credentials for an account with MFA
  enabled
- **THEN** the system returns `200 OK` with `{ mfaRequired: true, challengeToken }`, no `Set-Cookie`
  header, and no `user` object

#### Scenario: Wrong password
- **WHEN** a `POST /api/auth/login` request is made with a known email but incorrect password
- **THEN** the system returns `401 Unauthorized` with the message `"Invalid email or password"`

#### Scenario: Unknown email
- **WHEN** a `POST /api/auth/login` request is made with an email that does not exist
- **THEN** the system returns `401 Unauthorized` with the message `"Invalid email or password"`
- **AND** the response SHALL be indistinguishable from the wrong-password response (same status, same
  body)

#### Scenario: Missing credentials
- **WHEN** a `POST /api/auth/login` request is made with `email` or `password` absent
- **THEN** the system returns `400 Bad Request` with a descriptive error message

### Requirement: User logout
The system SHALL expose `POST /api/auth/logout`, which requires a valid `helio_session` cookie
identifying the session to delete. On success it SHALL delete the session row, clear the cookie (an
expired `Set-Cookie: helio_session=; Max-Age=0; ...`), and return `204 No Content`. The session SHALL
be permanently invalid after logout.

#### Scenario: Successful logout
- **WHEN** a `POST /api/auth/logout` request is made with a valid `helio_session` cookie
- **THEN** the system returns `204 No Content` with a `Set-Cookie` header clearing `helio_session`
- **AND** the session token is deleted from `user_sessions`

#### Scenario: Logout with invalid or missing session cookie
- **WHEN** a `POST /api/auth/logout` request is made with no `helio_session` cookie or an
  unrecognised one
- **THEN** the system returns `401 Unauthorized`

### Requirement: Session token validity
Session tokens issued by register or login SHALL be valid for 30 days from issuance. The `expiresAt`
field in the response body SHALL reflect the exact expiry timestamp in ISO-8601 format, and the
`Set-Cookie` header's `Max-Age` SHALL match the same duration (2,592,000 seconds).

#### Scenario: Token expiry field in response
- **WHEN** a session token is issued (via register or login)
- **THEN** the response body SHALL include `expiresAt` as an ISO-8601 timestamp approximately 30 days
  in the future
- **AND** the `Set-Cookie` header's `Max-Age` attribute SHALL be `2592000`

### Requirement: Password storage security
The system SHALL store all passwords as bcrypt hashes with a cost factor of at least 12. Plaintext
passwords SHALL never appear in logs, responses, or DB rows.

#### Scenario: Password not returned in any response
- **WHEN** any auth endpoint returns a user object
- **THEN** the response body SHALL NOT contain a `password`, `passwordHash`, or `password_hash` field

### Requirement: Registration starts email verification
A successful `POST /api/auth/register` SHALL create the account unverified, issue a verification link per the `email-verification`
capability, and return the user with `emailVerification`. Issuing or sending the link SHALL NOT delay the response on the email
provider and SHALL NOT fail the registration. A refused registration SHALL send no email.

#### Scenario: Registration with a slow provider
- **WHEN** the email provider has not answered yet
- **THEN** the `201` response has already been returned

#### Scenario: Duplicate address
- **WHEN** registration is refused with `409`
- **THEN** no email is sent to the existing account

### Requirement: Passwords have an upper length

A new password SHALL be at most 71 bytes in UTF-8, at sign-up and at password reset; a longer one SHALL be refused with
`400` and a message stating the limit. A login with a password over 71 characters, which no account can hold, SHALL be
answered like any wrong password. An account whose existing password is longer than 71 bytes but not longer than 71
characters SHALL still be able to sign in. No password SHALL appear in a log line or an error body.

#### Scenario: Too long at sign-up

- **WHEN** someone registers with a 72-byte password
- **THEN** the answer is `400` with the limit in the message, and no account is created

#### Scenario: Too long at login

- **WHEN** a login carries a 72-character password, for a known and for an unknown address
- **THEN** both answers are the normal `401`, and no log line contains the password

#### Scenario: Existing multi-byte password

- **WHEN** an existing account with a password of 40 characters and 80 bytes signs in
- **THEN** the login succeeds
