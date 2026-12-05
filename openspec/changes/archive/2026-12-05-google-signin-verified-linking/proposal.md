## Why

Google sign-in creates and signs in an account even when Google says the email is not verified, and a Google sign-in
for an email that already has a password account crashes with a 500 (unhandled `lower(email)` unique violation). The
Nov 24 security review flagged both (HEL-1856). Owner rulings of 2026-12-05 fix the rules: refuse unverified Google
sign-ins, never link accounts automatically, and tell the user which sign-in method an existing email uses.

## What Changes

- **BREAKING (behaviour):** `GET /api/auth/google/callback` refuses every sign-in, new or returning, whose profile has
  no email or whose `email_verified` is absent or not `true`: `403 {message, code: "GOOGLE_EMAIL_UNVERIFIED"}`, no
  user row created or updated, no session. The synthetic `google:<sub>@helio.invalid` account path is removed. An
  existing Google-only account whose Google profile has no verified email at sign-in time can no longer sign in.
- Google sign-in for an email that already belongs to another account is refused with a 409 and no link, no new row,
  no 500: `EMAIL_REGISTERED_WITH_PASSWORD` (sign in with your password) for a password account,
  `EMAIL_REGISTERED_WITH_OTHER_GOOGLE` (sign in with the Google account you used before) for a different Google id.
- `POST /api/auth/register` for an email held by a Google account answers `409 {message, code:
  "EMAIL_REGISTERED_WITH_GOOGLE"}` telling the user to continue with Google. A password-vs-password duplicate keeps
  today's `409 "email already registered"` body.
- The web client shows a distinct, clear message for each refusal (login page for the three Google cases, register
  page for the fourth) instead of the generic "Google sign-in failed".
- New contract `schemas/auth/auth-error-response.schema.json`; shared seam fixtures pin the four wire bodies.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `google-oauth-login`: callback refuses unverified / email-less profiles and email collisions.
- `email-password-auth`: registration conflict with a Google account carries a Google hint code.
- `google-oauth-callback-page`: backend refusal codes route to distinct login errors.
- `oauth-error-display`: login page renders a distinct message per refusal code.
- `audit-mutation-instrumentation`: a returning Google login is matched by `google_id` only; a refusal audits `auth.login.failed`.

## Impact

- Backend: `AuthService` (`completeOAuth`, `register`), `OAuthRoutes`, `AuthProtocol`, `UserRepository` (upsert split into update + insert).
- Frontend: `authService.ts`, `authSlice.ts`, `OAuthCallbackPage`, `LoginPage`, `RegisterPage`.
- Contracts: new auth error schema; `shared-test-fixtures/auth-errors/`.
- Docs: CLAUDE.md `HELIO_OWNER_EMAILS` row stays accurate (an unverified sign-in is now refused outright).

## Non-goals

- Proving the password to link a Google identity (owner ruling: not in scope).
- Revoking sessions an affected account already holds; password sign-up email verification (HEL-1715).
- Counting affected accounts in prod (the PR describes the query for the owner to run).
