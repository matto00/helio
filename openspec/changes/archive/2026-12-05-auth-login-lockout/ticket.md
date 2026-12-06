# HEL-499: Auth brute-force protection: login/register throttle + temporary lockout

## Description

`AuthRoutes` `/register` and `/login` (and `OAuthRoutes`) are unauthenticated and currently accept unlimited attempts,
so credential stuffing / password brute-forcing is unmitigated. `AuthService` does bcrypt verification (`scala-bcrypt`),
which is intentionally slow, making unthrottled login a CPU-abuse vector too.

Original scope (as filed 2026-07-22):

- Apply a stricter rate limit + progressive backoff to `/api/auth/login` and `/api/auth/register`, keyed on both client
  IP and the attempted account identifier (email).
- Add a temporary lockout: after N consecutive failed logins for an identifier within a window, reject further attempts
  for a cooldown with `429` (or `423 Locked`) + `Retry-After`, independent of whether the password is eventually
  correct. Do not reveal whether the account exists (uniform response/timing).
- Reset the failure counter on a successful authentication.
- Emit `auth.login.failed` / `auth.lockout` to the audit store if it exists; otherwise structured logs.

## Restated scope (owner rulings 2026-12-05, escalation HEL-499-1796510302227-19bece)

Premise validation found the ticket partly stale: the core rate-limit directive (HEL-495) shipped with authenticated
keying only, and no trusted client-IP extraction exists on main (split to HEL-837, unsolved). The audit store exists
and already records `auth.login.failed`. MFA (TOTP) now exists. See
`.concertino/runs/HEL-499/evidence/premise-validation.md`.

1. Scope: ship an email-keyed throttle and lockout now. Fix the Google-only (no password hash) no-bcrypt timing gap and
   prove the fix with a measurement. IP keying stays with HEL-837.
2. Lockout status: `429` with `Retry-After`, reusing `ServiceError.TooManyRequests`.
3. Defaults (driver-proposed, owner-accepted 2026-12-05): 5 failures per email in a 15-minute window, then a 15-minute
   cooldown. Each value is an env var with a WARN fallback. The counter resets only when a session is established.
4. Counter store: a database table, so the lockout holds across instances and deploys.
5. MFA: failed `mfa/verify` codes count against the same email. Only an established session resets the counter; a
   correct password alone does not. A locked email gets `429` before any challenge is issued.
6. Register: left unthrottled in this ticket. The PR documents that bounding enumeration through its `409` depends on
   HEL-837.
7. `auth.lockout` follows the existing audit convention: the raw email in the access-controlled audit store.
   Application logs mask the email.

## Acceptance criteria

- N+1 rapid failed logins for one email trigger lockout with `429` + `Retry-After`; correct credentials are rejected
  during cooldown and accepted after it (route testkit tests).
- Responses and timing do not distinguish "wrong password", "no such account", "account with no password" (Google-only)
  and, for lockout, "locked existing account" vs "locked unknown email" (timing proven by a measurement).
- The email-keyed limit demonstrably fires on `/api/auth/login` and on `/api/auth/mfa/verify`; the lockout holds across
  two backend instances sharing one database (DB-backed).
- `auth.login.failed` and `auth.lockout` are written to the audit store; application logs never carry a full email.
- The login page (and MFA verify page) show a clear lockout message with the wait time, pinned by a seam test against
  the real backend 429 body and header.
- New env vars documented in CLAUDE.md's env table as driver-proposed, owner-accepted 2026-12-05.
- `sbt compile test` green.

## Out of scope

- IP-keyed limits (HEL-837). Register throttling (HEL-837 dependency, documented). CAPTCHA. New MFA features.
