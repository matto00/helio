# api-token-lifecycle Specification

## Purpose
Defines who may create and revoke Personal Access Tokens (PATs) and how long a PAT may live, so that a leaked PAT can
never mint another credential or outlive a bounded lifetime.

## Requirements

### Requirement: Creating and revoking PATs requires a session
`POST /api/tokens` and `DELETE /api/tokens/:id` SHALL be served only to a caller authenticated by a session cookie. A
caller authenticated by a PAT (scoped or unscoped) SHALL receive `403` with an error body, and SHALL NOT create,
revoke or modify any token or write any `token.create`/`token.revoke` audit event. `GET /api/tokens` SHALL remain
available to an unscoped PAT, returning metadata only. Refresh-family routes for the MCP connector SHALL remain
PAT-only and unchanged.

#### Scenario: A PAT cannot mint a PAT
- **WHEN** `POST /api/tokens` is called with a valid unscoped PAT as bearer credential and no session cookie
- **THEN** the response is `403` and the caller's token count is unchanged

#### Scenario: A PAT cannot revoke a token
- **WHEN** `DELETE /api/tokens/:id` is called with a valid PAT for a token id the PAT's user owns
- **THEN** the response is `403` and that token still authenticates

#### Scenario: A session still creates and revokes
- **WHEN** a signed-in user calls `POST /api/tokens` then `DELETE /api/tokens/:id` with their session cookie
- **THEN** the responses are `201` and `204`

#### Scenario: A PAT can still list tokens and use refresh families
- **WHEN** an unscoped PAT calls `GET /api/tokens` and `POST /api/mcp-refresh-families`
- **THEN** the responses are `200` and `201` as before this change

### Requirement: PATs have a default and a maximum lifetime
`POST /api/tokens` SHALL give a token created without `expiresInDays` an expiry of 90 days after creation.
`expiresInDays` SHALL be an integer from 1 to 365; a value above 365 SHALL be rejected with `400` naming the maximum,
never clamped, and SHALL create no token. The create response's `expiresAt` SHALL always be non-null.

#### Scenario: Default expiry
- **WHEN** a session calls `POST /api/tokens` with `{"name": "x"}`
- **THEN** the response's `expiresAt` is 90 days after its `createdAt`

#### Scenario: Maximum accepted
- **WHEN** a session calls `POST /api/tokens` with `expiresInDays: 365`
- **THEN** the response is `201` with `expiresAt` 365 days after `createdAt`

#### Scenario: Over the maximum is refused
- **WHEN** a session calls `POST /api/tokens` with `expiresInDays: 366`
- **THEN** the response is `400`, its message names 365, and no token is created

### Requirement: Existing PATs are capped to the maximum lifetime
On deployment, every existing PAT whose expiry is absent or later than 365 days after the migration time SHALL be
given an expiry of exactly 365 days after the migration time. A PAT whose expiry is already within that bound SHALL be
unchanged, and no PAT SHALL be expired or deleted by this step. This SHALL hold when migrations run as a role that does
not bypass row-level security.

#### Scenario: A non-expiring PAT gets a bounded expiry
- **WHEN** the migration runs over a PAT with no expiry
- **THEN** that PAT's expiry is 365 days after the migration time and it still authenticates

#### Scenario: A short-lived PAT is untouched
- **WHEN** the migration runs over a PAT expiring in 30 days
- **THEN** that PAT's expiry is unchanged

### Requirement: A password reset revokes every PAT
A completed password reset SHALL delete every PAT of the account, scoped ones included, and with them every MCP
connection they back. `POST /api/tokens` SHALL create a token only while the calling session still exists at the moment of
the insert; otherwise it SHALL answer `401` and create nothing.

#### Scenario: Reset
- **WHEN** the owner of two PATs, one of them scoped, resets the password
- **THEN** both PATs answer `401` and `GET /api/tokens` lists none

#### Scenario: Session ended during a create
- **WHEN** the calling session is deleted after authentication and before the insert
- **THEN** the answer is `401` and no PAT exists
