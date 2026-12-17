## MODIFIED Requirements

### Requirement: Accounts record whether their address is verified

The system SHALL store when a user's email address was verified. A Google account SHALL be verified from creation. A
password account SHALL start unverified, including every password account that existed before this capability; those
SHALL keep their tier and their ability to sign in, and no email SHALL be sent to them unless they ask for a link or a
password reset is requested for their address. A returning Google sign-in SHALL mark an unverified Google account
verified when the verified profile email equals the stored email, sending no email. Verification SHALL NOT change any
account's tier.

#### Scenario: Existing accounts after the migration

- **WHEN** the migration runs on a database with a password account on tier `beta` and a Google account
- **THEN** the password account is unverified and still `beta`, and the Google account is verified

#### Scenario: Google account created by an older backend

- **WHEN** a Google account has no verification time and its owner signs in again with the same verified email
- **THEN** the account is verified and no welcome email is sent

#### Scenario: An allowlisted password account never becomes owner

- **WHEN** an address on `HELIO_OWNER_EMAILS` registers with a password and then verifies the address
- **THEN** its tier is `free` before and after verification, and after a later password login

## ADDED Requirements

### Requirement: Reset requests for unverified accounts send the verification link

A password reset requested for an unverified password account SHALL send that account's verification link under the same
limits (60 seconds, 5 per 24 hours), and no other email. After a signed-out user verifies, `/verify-email` SHALL offer a
way to request the password reset.

#### Scenario: Forgotten password on an unverified account

- **WHEN** a reset is requested for an unverified password account
- **THEN** one email with a `/verify-email#token=` link is sent, saying the address must be confirmed before the
  password can be reset

#### Scenario: After verifying signed out

- **WHEN** the signed-out user verifies the address
- **THEN** the page offers both signing in and resetting the password
