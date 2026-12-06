## ADDED Requirements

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

## MODIFIED Requirements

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
