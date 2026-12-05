## MODIFIED Requirements

### Requirement: A first-time Google OAuth signup writes an auth.register event
`AuthService.completeOAuth` SHALL write an `auth.register` audit event, in addition to its existing
login-outcome event, when it creates a new account for a verified Google profile whose `google_id` and
email match no existing user. A returning Google login (an existing account matched by `google_id`) SHALL
write no `auth.register` event. A refused Google sign-in (codes `GOOGLE_EMAIL_UNVERIFIED`,
`EMAIL_REGISTERED_WITH_PASSWORD`, `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`) SHALL write exactly one
`auth.login.failed` event with a null actor and metadata `{identifier, reason}` (`identifier` the
normalized email or `""`, `reason` the refusal code), and SHALL write no `auth.register`, `auth.login` or
`auth.login.challenged` event. No audit metadata SHALL contain a token or the Google `sub`.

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
  `{identifier, reason}` where `reason` is that code
- **AND** no `auth.register`, `auth.login` or `auth.login.challenged` event is written, and the metadata
  holds no token or Google `sub`
