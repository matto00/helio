## Why

A password user who forgets the password cannot recover the account; the only fix today is editing the database by hand.
The public release needs self-service recovery that does not reveal who has an account and does not weaken MFA.

## What Changes

- "Forgot password?" on the sign-in page, a `/forgot-password` form and a `/reset-password` page.
- Three public endpoints: is reset available, request a reset, use a link.
- A verified password account gets a 1-hour single-use link; a Google-only account gets a "sign in with Google" mail; an
  unverified password account gets its verification link (the only mail it may get) and can then ask again; an unknown
  address gets nothing. The answer is the same in every case and is sent before any account lookup.
- Using a link changes the password, spends every reset link, ends every session and pending MFA sign-in in one
  transaction, then mails a notice.
- The same transaction revokes every personal access token and MCP connection (owner ruling 2026-12-16); the reset page says
  so before the user commits.
- A sign-in that checked the old password cannot produce a session after the reset commits.
- New passwords over 71 bytes are refused with a clear message at sign-up and reset. Today bcrypt throws, with the password
  in the exception text.

## Capabilities

### New Capabilities

- `password-reset`: requesting, sending and using password-reset links.

### Modified Capabilities

- `email-verification`: a reset request for an unverified account sends its verification link.
- `auth-login-lockout`: a reset clears the lockout of an account without MFA.
- `email-password-auth`: upper password length.
- `api-token-lifecycle`: a reset revokes every token; a token needs a live session at the moment it is created.
- `google-signin-button`: correct a stale scenario about the disabled state.

## Impact

Backend auth services, repositories, routes and wiring; one additive grant migration; frontend auth pages, routing,
hosting headers and service-worker denylist; schemas, docs, privacy page. New optional variable
`AUTH_PASSWORD_RESET_IP_LIMIT`.

## Non-goals

A signed-in "change password" setting, "sign out everywhere" in Settings and idle timeouts (HEL-1865), revoking
share links, access granted to others or connector completion links, and adding a password to a Google-only account.
