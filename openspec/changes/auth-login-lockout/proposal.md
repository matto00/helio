## Why

`POST /api/auth/login` and `POST /api/auth/mfa/verify` accept unlimited attempts: the HEL-495 limiter only keys on an
authenticated principal, so password guessing against one account is unbounded and bcrypt makes it a CPU sink. An
account with no password hash (Google-only) also answers a failed login without running bcrypt, so its timing
reveals that it exists.

## What Changes

- An email-keyed, database-backed failure counter guards password login and the MFA verify step. After 5 failed
  attempts for one email within 15 minutes, that email is locked for 15 minutes: every login and verify attempt for
  it gets `429` with `Retry-After`, even with the correct password. Unknown emails lock exactly like known ones.
- Only an established session clears the counter. A correct password that leads to an MFA challenge does not.
- The Google-only login path runs the same dummy bcrypt as the unknown-account path; a measurement proves the three
  failure cases are indistinguishable by timing.
- `auth.lockout` is written to the audit store (raw email, like `auth.login.failed`). Application logs mask the email.
- The `429` body message states the wait in whole minutes, so the login and MFA verify pages show it with no header
  read (prod is cross-origin and CORS does not expose `Retry-After` today).
- Three env vars (`AUTH_LOGIN_MAX_FAILURES`, `AUTH_LOGIN_FAILURE_WINDOW_SECONDS`, `AUTH_LOGIN_LOCKOUT_SECONDS`), each
  with a WARN fallback; documented in CLAUDE.md.

## Capabilities

### New Capabilities

- `auth-login-lockout`: email-keyed failed-login counting and temporary lockout for password login and MFA verify,
  uniform responses and timing, audit signals, and the client lockout message.

### Modified Capabilities

(none: the new capability states the added behavior; existing auth specs keep their requirements.)

## Non-goals

- IP-keyed limits (HEL-837 owns trusted client-IP extraction).
- Throttling `/api/auth/register`; its `409` enumeration bound depends on HEL-837 and is documented in the PR.
- CAPTCHA, new MFA features, Google OAuth throttling.

## Impact

- Backend: new `login_attempts` table (Flyway, deny-all RLS, privileged pool), new repository and throttle service,
  `AuthService.login`, `MfaService.verifyLogin`, wiring, scheduler-tick cleanup.
- Frontend: seam tests pinning that the login and MFA verify pages render the real `429` body; page code only if
  those tests are red.
- Docs: CLAUDE.md env table.
