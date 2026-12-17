## ADDED Requirements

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
