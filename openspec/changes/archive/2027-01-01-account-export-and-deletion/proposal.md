## Why

People have a right to have their data removed. Helio has no account deletion: no route, and `DELETE FROM users` fails.
It must exist before launch and before Twitch sign-in is on for users (HEL-562, owner decision 2026-12-25).

## What Changes

- Settings gets a **Delete account** section: what goes, what stays, no way back.
- The user confirms with their password, or with a fresh Google sign-in when the account has no password, and with a
  second-factor code when one is on. Access tokens cannot do it.
- All access ends in the same moment: sessions, access tokens, connected apps, links, sharing, webhook addresses. The
  email address is free again.
- A background job then deletes everything the user owns, including stored files, through the existing queue. It
  survives restarts and two server instances, and retries until it is done.
- Other people's work survives: what the user made inside another user's dashboard or pipeline is handed to that user,
  and a pipeline that read a source of the deleted user gets a placeholder source: its next run fails and its saved results stay.
- New audit records of failed sign-ins and lockouts no longer hold the typed email address (owner, 2027-01-01).
- One audit entry for the request and one for the completed deletion, with the user id only.

## Capabilities

### New Capabilities
- `account-deletion`: requesting, confirming, carrying out and describing the deletion of an account.

### Modified Capabilities
- `audit-mutation-instrumentation`, `auth-login-lockout`: records of failed sign-ins and lockouts hold no email address.
- `user-reference-integrity`: the inventory must name how account deletion covers every table with user data, and a test
  fails for a table that is not covered.

## Impact

Migration V182 (table `account_deletions`, column `users.deletion_requested_at`), auth services, a scheduler-tick
service, `GET`/`POST /api/account/deletion`, schemas, the settings page, the API contract skill and the inventory.

## Non-goals

The data export (own ticket), ageing out audit rows (HEL-2021), clearing old audit rows, a way
back, an email about the deletion, scheduled retention.
