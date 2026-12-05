## MODIFIED Requirements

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
