## MODIFIED Requirements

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
