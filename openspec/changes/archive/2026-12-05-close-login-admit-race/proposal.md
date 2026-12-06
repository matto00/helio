## Why

HEL-499's login lockout admits an attempt with two statements (`INSERT ... ON CONFLICT DO NOTHING`, then
`SELECT ... FOR UPDATE`). A concurrent `reset` or `cleanupStale` that deletes the row between them makes the select
return nothing and the login answer `500`. Separately, the dummy bcrypt that makes a Google-only account fail as slowly
as an unknown email has no CI guard: deleting it leaves every CI test green.

## What Changes

- Admission acquires (or creates) and locks the email's counter row in ONE statement, an upsert that always returns
  the current row, so no delete can land between "the row exists" and "the row is locked". The charge/refuse decision
  and its write are unchanged.
- A deterministic repository test forces the delete-between-statements interleaving with a second connection; red on
  the current code (a thrown error), green after.
- `AuthService` takes its password-verification function as a defaulted constructor parameter (production default is
  the existing bounded bcrypt check), so a test can count calls. A route-level test asserts the Google-only,
  unknown-email and wrong-password failure paths each perform exactly one bcrypt verification.

## Capabilities

### New Capabilities

### Modified Capabilities
- `auth-login-lockout`: adds a requirement that admitting an attempt never errors when the email's counter is removed
  concurrently, and modifies "Responses do not reveal whether an account exists" so its one-bcrypt-per-failure
  property is also checked by a timing-free automated test.

## Impact

- `backend/.../persistence/auth/LoginAttemptRepository.scala` (admit), `backend/.../services/auth/AuthService.scala`
  (seam), new and existing specs under `backend/src/test/scala/.../auth/`.
- No migration, no API, schema or frontend change. `ApiRoutesServiceWiring.scala` is not touched.

## Non-goals

- Any change to HEL-499's observable lockout behaviour (thresholds, windows, `429`/`Retry-After`, reset/refund rules).
- Timing-threshold tests; the opt-in `LoginTimingMeasurementSpec` stays as it is.
