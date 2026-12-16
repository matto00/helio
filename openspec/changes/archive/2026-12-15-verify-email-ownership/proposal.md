## Why

Password sign-up accepts any address without proof of ownership, so beta requests can name an address nobody controls and
a typo silently breaks anything later sent by email. The public release needs ownership proven without locking anyone out.

## What Changes

- Password sign-up issues a single-use 24-hour link and emails it; the page behind the link verifies with an explicit POST.
- `users` records when an address was verified. Google accounts are verified; existing password accounts start unverified.
- A reusable, purpose-scoped, hashed email-link token store (HEL-1716 will add password reset on top of it).
- `POST /api/auth/email-verification/send` (session only, rate-limited) and public `POST /api/auth/email-verification/confirm`.
- Every user payload carries `emailVerification`; the app shell shows a banner until the address is verified.
- Beta request and redeem are refused with `403 EMAIL_UNVERIFIED` until verified.
- One welcome email when an address first becomes verified (including a newly created Google account).
- New backend variable `HELIO_APP_URL`, the public frontend origin used in links.

## Capabilities

### New Capabilities
- `email-verification`: verification state, link issue/resend/confirm, banner and link page, welcome email.

### Modified Capabilities
- `email-password-auth`: registration issues the link and returns `emailVerification`.
- `beta-access-request`, `invite-code-redemption`: an unverified caller is refused.
- `production-deployment-docs`: `HELIO_APP_URL` is set and documented.
- `settings-beta-access-ui`: an unverified free user is told to verify first.

## Impact

Backend auth services, routes, wiring, migration V160, email config; frontend auth feature, app shell, Settings, landing
beta button; `schemas/auth/`, `shared-test-fixtures/email-verification/`; deploy config, `CLAUDE.md`, e2e auth helper.

## Non-goals

- Password reset (HEL-1716), IP-based rate limiting (HEL-837), changing an account's address, linking Google and password
  accounts, HTML email templates (HEL-532), granting or changing any tier on verification.
