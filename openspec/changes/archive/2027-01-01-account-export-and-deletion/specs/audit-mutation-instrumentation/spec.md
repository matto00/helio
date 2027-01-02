## MODIFIED Requirements

### Requirement: Auth and token lifecycle events are audited
Successful and failed login, registration, logout, PAT creation, and PAT revocation SHALL each
write exactly one audit event with a stable `auth.*`/`token.*` action namespace.

#### Scenario: Successful login writes one audit row
- **WHEN** a user successfully logs in
- **THEN** exactly one audit event is written with action `auth.login`, actor set to the
  authenticated user

#### Scenario: Failed login writes one audit row with no secret material
- **WHEN** a login attempt fails
- **THEN** exactly one audit event is written with action `auth.login.failed`, a null actor user
  id, and `metadata` with a fixed `reason` code and, when the address belongs to an account, its
  `userId`, but no email address, nothing derived from it, no password and no other secret

#### Scenario: Failed login for an unknown address
- **WHEN** a login attempt names an address that belongs to no account
- **THEN** the audit event holds the reason `unknown_address` and nothing that names or is derived from the address

#### Scenario: PAT revocation writes one audit row
- **WHEN** an API token is revoked
- **THEN** exactly one audit event is written with action `token.revoke`, `resource_type` `token`,
  and `resource_id` set to the revoked token's id

### Requirement: A first-time Google OAuth signup writes an auth.register event
`AuthService.completeOAuth` SHALL write an `auth.register` audit event, in addition to its existing
login-outcome event, when it creates a new account for a verified Google profile whose `google_id` and
email match no existing user. A returning Google login (an existing account matched by `google_id`) SHALL
write no `auth.register` event. A refused Google sign-in (codes `GOOGLE_EMAIL_UNVERIFIED`,
`EMAIL_REGISTERED_WITH_PASSWORD`, `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`) SHALL write exactly one
`auth.login.failed` event with a null actor and metadata `{reason}` (the refusal code), and SHALL write no `auth.register`, `auth.login` or
`auth.login.challenged` event. No audit metadata SHALL contain a token, the Google `sub` or the email address.

#### Scenario: First-time Google signup writes both auth.register and a login row
- **WHEN** a Google OAuth exchange completes for a verified profile whose `google_id` and email have no
  existing account
- **THEN** exactly one `auth.register` audit event is written, and exactly one login-outcome event
  (`auth.login` or `auth.login.challenged`) is also written

#### Scenario: Returning Google login writes no auth.register row
- **WHEN** a Google OAuth exchange completes for a verified profile whose `google_id` already has an account
- **THEN** no `auth.register` audit event is written, and exactly one login-outcome event is
  written

#### Scenario: A refused Google sign-in writes exactly one auth.login.failed row
- **WHEN** a Google OAuth exchange is refused with any of `GOOGLE_EMAIL_UNVERIFIED`,
  `EMAIL_REGISTERED_WITH_PASSWORD` or `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`
- **THEN** exactly one `auth.login.failed` audit event is written with a null actor and metadata
  `{reason}` where `reason` is that code
- **AND** no `auth.register`, `auth.login` or `auth.login.challenged` event is written, and the metadata
  holds no token, Google `sub` or email address
