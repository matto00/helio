## Standing Constraints

- [C1] Owner rulings 2026-12-05 (ticket.md) are binding: email-keyed only (no IP keying), 429 + Retry-After, defaults 5/900s/900s via env vars with WARN fallback, DB-backed counter, MFA verify failures count, only an established session resets, register untouched, auth.lockout raw email in audit store and masked email in logs.
- [C2] HEL-1856 fence (RETIRED 2026-12-05: HEL-1856 merged as bbd25d47c and this branch is based on it). Build on HEL-1856's versions of the auth files; do not add a lockout code to its coded auth-error contract.
- [C3] Red first: each behavior test is committed failing (as .txt evidence) before its implementation; each guard is shown failable by a named mutation.
- [C4] Migration V number taken from origin/main after merging main, immediately before the final gate.

### Backend

## 1. Store and config

- [x] 1.1 Add `V<next>__login_attempts.sql` (D1: hashed key, deny-all RLS, FORCE, GRANT incl. UPDATE to helio_privileged); verify Flyway applies on the lane DB
- [x] 1.2 Add `LoginThrottleConfig` with `fromEnv` and per-variable parse functions (D6); verify by unit test incl. `abc`, `0`, missing
- [x] 1.3 Add `LoginAttemptRepository` (`admit`, `refund`, `reset`, `cleanupStale`) on `withSystemContext` with the D2 transaction; verify by repository spec incl. concurrent admits never exceeding max

## 2. Throttle and integration

- [x] 2.1 Add `LoginThrottle` (email key, admission, 429 message D7, `auth.lockout` audit + masked WARN D5, `maskEmail`); verify by unit spec
- [x] 2.2 `AuthService.login`: optional throttle, admit before lookup, reset/refund/charge outcomes (D2/D3); verify by route specs in 4.x
- [x] 2.3 `AuthService.login`: dummy bcrypt in the no-password-hash branch (D4); verify by the 4.6 measurement
- [x] 2.4 `MfaService.verifyLogin`: optional throttle, admit on the challenge user's email before the code check (D3); verify by 4.4
- [x] 2.5 Wire one `LoginThrottle` into AuthService and MfaService in `ApiRoutes` wiring; cleanup call in `PipelineSchedulerService.tick` (D8); verify the app boots on the lane DB

### Frontend

## 3. Client message

- [x] 3.1 Add `LoginPage.lockout.test.tsx` and `MfaVerifyPage.lockout.test.tsx` reading `shared-test-fixtures/auth-lockout/*.json`; change page code only if red

### Tests

## 4. Acceptance

- [x] 4.1 Route spec: 5 failed logins then the 6th with the correct password is 429 + Retry-After + message, no cookie; after the cooldown (injected clock or 1-second config) the correct password succeeds
- [x] 4.2 Route spec: unknown email locks with identical status, headers and body; Google-only account fails with the same 401
- [x] 4.3 Route spec: success resets; MFA challenge neither resets nor counts; locked MFA account gets 429 and no challenge row
- [x] 4.4 Route spec: failed mfa/verify codes count; at the max a valid code is 429; a Google-initiated (completeOAuth) challenge on a locked email is 429 at verify
- [x] 4.5 Two independently constructed LoginThrottle + LoginAttemptRepository instances on one DB: a lock via one is seen by the other; audit spec: one `auth.lockout` with identifier, log line masked
- [x] 4.6 Timing measurement (D4): five cases, fresh email per 401 sample, every sample's status asserted, counts + median + p90 before/after in `measurements.md`
- [x] 4.7 Seam spec drives real login and mfa/verify routes and asserts `shared-test-fixtures/auth-lockout/{login,mfa-verify}-locked.json` ({status, retryAfter, body})
- [x] 4.8 Grant/RLS check on ProductTelemetryDbHarness (has_table_privilege x4, deny-all policy, relforcerowsecurity), red by "drop UPDATE from the GRANT"; add login_attempts to cleanDb helpers; count failed logins per email per whole spec in backend tests and e2e and fix
- [x] 4.9 CLAUDE.md env rows (driver-proposed, owner-accepted 2026-12-05); full backend suite in shards and frontend jest green
