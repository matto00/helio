## MODIFIED Requirements

### Requirement: Lockout is audited and logs mask the email

The system SHALL record `auth.login.failed` for each failed attempt as today, and SHALL record one `auth.lockout` audit
event when a failed attempt brings an email to the maximum, with a fixed reason code and the `userId` of the account if there is one
as metadata, no actor, no password, no email address and nothing derived from it. Application log lines about a lockout SHALL NOT contain the full email.

#### Scenario: Lockout audit event

- **WHEN** the 5th failed login for an email is recorded
- **THEN** exactly one `auth.lockout` audit event is written without the email in any field, and the WARN log line shows only
  a masked form of it
