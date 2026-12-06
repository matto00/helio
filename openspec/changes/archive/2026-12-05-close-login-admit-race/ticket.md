# HEL-1989: Close the login-attempt admit race and guard the Google-only dummy bcrypt in CI

## Description

HEL-499 added an email-keyed login lockout backed by the `login_attempts` table (V152). Review left two gaps.

1. **Rare 500 in `LoginAttemptRepository.admit`.** `admit` runs `INSERT ... ON CONFLICT DO NOTHING` and then
   `SELECT ... FOR UPDATE`. If a concurrent `reset` (a session was established) or the scheduler-tick `cleanupStale`
   deletes the row between those two statements, `.head` throws and that one login answers `500`. It fails closed and
   never lets an attempt through, but it is still an error a user can hit.
2. **No CI guard for the Google-only dummy bcrypt.** `AuthService.login` now runs a dummy bcrypt when an account has no
   password hash, so a Google-only account fails in the same time as an unknown email. Only the opt-in
   `LoginTimingMeasurementSpec` (`HELIO_LOGIN_TIMING=1`) turns red if that call is removed. Every CI test stays green.

## Scope

- Make admission one atomic statement with no read-after-insert gap, for example
  `INSERT ... ON CONFLICT DO UPDATE ... RETURNING`, keeping HEL-499's semantics: charge before check, refuse while
  locked, reset on window or lock expiry.
- Add a deterministic CI test that fails if the dummy bcrypt is removed from the no-password-hash branch, for example a
  bcrypt-call counter seam. Not a timing threshold.

## Acceptance criteria

- A test that deletes the row between admission steps (or forces that interleaving) gets no `500`. Shown red against
  the current code.
- The existing lockout specs (`LoginAttemptRepositorySpec`, `LoginLockoutRoutesSpec`, `LoginLockoutAuditSpec`,
  `LoginLockoutSeamSpec`) stay green. The concurrency test still turns red if the lock is removed.
- Removing the dummy bcrypt for a Google-only account turns a CI test red (named mutation).

## Binding owner rulings (HEL-499, 2026-12-05; must not change)

Per-email lockout; 5 failures in 15 minutes then a 15-minute lock; `429` with `Retry-After`; counters in the DB table;
charge before check; only an established session resets; a correct password that leads to an MFA challenge gives its
charge back without resetting; failed MFA codes count. Any change to observable behaviour beyond removing the `500` is
out of scope.

origin_kind: followup
origin_ticket: HEL-499
