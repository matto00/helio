# auth-login-lockout Specification

## Purpose
Bound password guessing against any single email by counting failed sign-in attempts per email in a shared store and
locking that email for a cooldown, without revealing whether an account exists.

## Requirements

### Requirement: Failed sign-in attempts lock an email

The system SHALL count failed password logins (`POST /api/auth/login`) and failed MFA verifications
(`POST /api/auth/mfa/verify`) per normalized email (trimmed, lowercased). When the count reaches the configured maximum
(default 5) within the configured window (default 900 seconds, measured from the first counted attempt), the email
SHALL be locked for the configured cooldown (default 900 seconds). While locked, every login and MFA verify attempt for
that email SHALL be answered `429` with a `Retry-After` header (whole seconds until the lock ends, at least 1) and a
body `{"message": "Too many sign-in attempts. Try again in N minutes."}` (N the remaining minutes rounded up, at least
1; "1 minute" when N is 1), whether or not the password or code is correct, and no password check or MFA challenge SHALL take place. The count
SHALL be shared by every backend instance using the same database and SHALL survive a restart.

#### Scenario: The attempt after the maximum is refused

- **WHEN** 5 logins for one email fail within 15 minutes and a 6th attempt arrives with the correct password
- **THEN** the 6th attempt is answered `429` with `Retry-After` and the lockout message, and no session cookie is set

#### Scenario: The lock ends after the cooldown

- **WHEN** an email is locked and the cooldown has elapsed
- **THEN** a login with the correct password succeeds and establishes a session

#### Scenario: A window that expires resets the count

- **WHEN** 4 logins for an email fail and the window elapses before another attempt
- **THEN** the next failed attempt counts as the first of a new window

#### Scenario: The lock holds across instances

- **WHEN** two backend instances share one database and an email is locked through one of them
- **THEN** a login for that email through the other instance is answered `429`

#### Scenario: A locked email gets no MFA challenge

- **WHEN** an email of an MFA-enrolled account is locked and a login arrives with the correct password
- **THEN** the response is `429` and no MFA challenge is created

#### Scenario: Failed MFA codes count against the email

- **WHEN** a correct password is followed by failed `mfa/verify` codes until the email's count reaches the maximum
- **THEN** further verify attempts for that account, including with a valid code, are answered `429`

#### Scenario: A Google-initiated MFA challenge on a locked email

- **WHEN** an MFA-enrolled account's email is locked and a Google sign-in for it issues an MFA challenge
- **THEN** `mfa/verify` for that challenge is answered `429`, even with a valid code

### Requirement: Only an established session resets the count

A login or MFA verification that establishes a session SHALL clear that email's count and any lock state. A completed
password reset SHALL clear them too, but only for an account without enabled MFA; for an account with MFA the reset
SHALL leave them unchanged, since the same count bounds guesses of its codes. Requesting a reset SHALL change nothing. A
correct password that results in an MFA challenge SHALL NOT clear the count, and SHALL NOT itself add to it.

#### Scenario: Success resets

- **WHEN** 4 logins fail and the 5th succeeds and establishes a session
- **THEN** the next 4 failed attempts are answered `401`, not `429`

#### Scenario: A challenge does not reset

- **WHEN** 3 logins for an MFA-enrolled account fail and a 4th with the correct password returns an MFA challenge
- **THEN** the email's count is still 3

#### Scenario: Password reset on a locked account without MFA

- **WHEN** a locked email's account has no MFA and its password is reset
- **THEN** signing in with the new password succeeds at once

#### Scenario: Password reset on a locked account with MFA

- **WHEN** a locked email's account has MFA enabled and its password is reset
- **THEN** sign-in and `mfa/verify` stay `429` until the lock ends

### Requirement: Responses do not reveal whether an account exists

Failed logins for an unknown email, for an existing account with a wrong password, and for an existing account with no
password (Google-only) SHALL return the same `401` status and body and SHALL each perform one bcrypt verification so
their response times are indistinguishable. An unknown email SHALL be counted and locked exactly like an existing one,
with the same `429` status, headers and body, and a refused attempt SHALL take the same time for an existing and an
unknown email. Both timing claims SHALL be shown by a recorded measurement. That each of the three failures performs
exactly one bcrypt verification SHALL also be checked by an automated test that does not depend on timing.

#### Scenario: Locked emails are refused alike

- **WHEN** a locked existing email and a locked unknown email each attempt a login
- **THEN** both get the identical `429` response, with median response times within the measured tolerance

#### Scenario: Google-only account fails like an unknown email

- **WHEN** a password login names an existing account that has no password
- **THEN** the response is the same `401` as an unknown email, after a bcrypt verification

#### Scenario: Unknown email locks

- **WHEN** 5 logins for an email with no account fail and a 6th arrives
- **THEN** the 6th is answered `429` with the same headers and body as a locked existing account

#### Scenario: Each failed password check is verified exactly once

- **WHEN** a password login fails for an unknown email, for a Google-only account, or for a wrong password
- **THEN** exactly one bcrypt verification is performed, the unknown-email and Google-only cases against the shared
  dummy hash, as counted by an automated test without any timing threshold

### Requirement: Lockout is audited and logs mask the email

The system SHALL record `auth.login.failed` for each failed attempt as today, and SHALL record one `auth.lockout` audit
event when a failed attempt brings an email to the maximum, with a fixed reason code and the `userId` of the account if there is one
as metadata, no actor, no password, no email address and nothing derived from it. Application log lines about a lockout SHALL NOT contain the full email.

#### Scenario: Lockout audit event

- **WHEN** the 5th failed login for an email is recorded
- **THEN** exactly one `auth.lockout` audit event is written without the email in any field, and the WARN log line shows only
  a masked form of it

### Requirement: Limits are configurable with safe fallbacks

The maximum, window and cooldown SHALL be read from `AUTH_LOGIN_MAX_FAILURES`, `AUTH_LOGIN_FAILURE_WINDOW_SECONDS` and
`AUTH_LOGIN_LOCKOUT_SECONDS`. A missing value SHALL use the default; a non-numeric value or a value below 1 SHALL use the
default and log a WARN naming the variable.

#### Scenario: Invalid value falls back

- **WHEN** `AUTH_LOGIN_MAX_FAILURES` is `abc`
- **THEN** the maximum is 5 and a WARN names `AUTH_LOGIN_MAX_FAILURES`

### Requirement: The client shows the lockout wait

The login page and the MFA verify page SHALL show the `429` body message, which states the wait time, in their error
area. The `429` status, `Retry-After` header and body of both routes SHALL be pinned by a seam test against the real
backend routes.

#### Scenario: Login page shows the wait

- **WHEN** a login is answered with the server's lockout `429` body
- **THEN** the login page shows "Too many sign-in attempts. Try again in N minutes."

### Requirement: Admitting an attempt never errors on a concurrently removed counter

Charging a sign-in attempt SHALL succeed when the email's counter is removed at the same moment by another request
(a session being established for that email) or by the periodic cleanup of stale counters. Such an attempt SHALL be
charged against a fresh count, exactly as if the counter had been removed just before the attempt, and SHALL NOT
answer a server error.

#### Scenario: The counter is reset while an attempt is being admitted

- **WHEN** a sign-in attempt is being admitted for an email and, before it is charged, that email's counter is removed
  because a session was established
- **THEN** the attempt is charged as the first failure of a new window and the request gets the ordinary sign-in
  response, never a `500`

#### Scenario: The counter is cleaned up while an attempt is being admitted

- **WHEN** a sign-in attempt is being admitted for an email whose stale counter is removed by the periodic cleanup at
  the same moment
- **THEN** the attempt is charged as the first failure of a new window, never a `500`
