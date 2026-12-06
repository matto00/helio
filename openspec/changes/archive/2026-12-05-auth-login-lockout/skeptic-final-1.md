## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `59ecde2784c6a5493d482829c6f950f5bf268c73` against the live-resolved base `c1856b5ec2382f82a6acc1617187ae6149f568d5`
(`resolve-review-base.sh` exit 0). origin/main was re-fetched and is still at `c1856b5ec`. V152 is still the newest migration on the
branch and on origin/main, so there is no collision. The spawn-cwd guard returned READY.

### What I verified (with evidence)

**Tests I re-ran myself**
- Backend, run with `nice -n 19 sbt -J-Xmx3g "testOnly ..."`. The suites were `com.helio.api.routes.auth.*`, `com.helio.services.auth.*`,
  `LoginAttempt*` (repository and grants), `ApiRoutesLoginOwnershipSpec`, `AuditMutationInstrumentationSpec`,
  `PublicRouteOwnerIdLeakApiSpec`, `RlsPolicyGuardSpec`, `PipelineSchedulerServiceSpec` and
  `PipelineSchedulerServiceMaintenanceHooksSpec`. Result: `Total number of tests run: 436`, `succeeded 436, failed 0, canceled 1`, exit 0.
  The one cancel is the opt-in timing harness (`HELIO_LOGIN_TIMING` unset), which is expected.
- Frontend: `npm ci`, then `npx jest --maxWorkers=3 src/features/auth`. Result: 16 suites and 145 tests passed, including both lockout seam tests.
- I did not re-run the full 8-shard backend suite. For that I rely on the per-shard numbers pasted in evaluation-1.md (12,055 passed,
  0 failed). The merge commit changes only e2e and archived docs; I confirmed this with `git diff --stat`, which shows no
  backend, frontend, fixture or schema files.

**AC1: N+1 failures give 429 with Retry-After; the correct password is refused during the cooldown and accepted after it**
- `LoginAttemptRepository.admit` (lines 165-191) runs one `withSystemContext` transaction. I confirmed that
  `DbContext.withSystemContext` = `privilegedDb.run(action.transactionally)`. The transaction does INSERT ON CONFLICT DO NOTHING, then
  SELECT ... FOR UPDATE, then refuses if a lock is live. Otherwise it resets an expired window or past lock and charges one attempt,
  locking when the count reaches the maximum. `AuthService.login` admits before `findByEmail`.
- Route proofs in `LoginLockoutRoutesSpec`:
  - Five 401s, then 429 with `Retry-After: 900`, the 15-minutes body and no cookie (lines 24-33).
  - A correct login succeeds after 901 s on the injected clock (lines 35-44).
  - An expired window starts a new count (lines 46-53). If the window did not reset, the second batch's 2nd attempt would be a 429.

**AC2: responses and timing do not reveal whether an account exists**
- The Google-only branch now runs `isBcryptedBounded(DummyHash)` (AuthService diff). All three failure paths go through `rejected`, so the 401 is the same.
- The 429 path refuses before any account-dependent work (`validateLoginRequest` is pure, then `admit`), so a locked known email and
  a locked unknown email take the same code path.
- I checked whether a different spelling of an email could slip past the throttle. It cannot: `validateLoginRequest` normalizes,
  `findByEmail` compares `lower(email)` to the same normalized string, and the key is the sha256 of that string. Any input that matches
  an account produces the same key.
- Timing: measurements.md (executor) and evaluation-1.md (an independent re-run) agree. 401 medians are within about 2.2%. 429
  medians are 0.78 ms and 0.86 ms apart, inside the pre-agreed 1 ms floor. The before-fix run shows the Google-only case at 10 ms
  against 188 ms, which is the red. I did not run the harness a third time; two pasted runs that agree are unambiguous.

**AC3: the limit fires on login and on mfa/verify, and holds across instances**
- `MfaService.verifyLogin` admits on the challenge user's email before checking the code.
- Route tests cover these cases (lines 100-153):
  - 429 at the maximum.
  - No challenge created while locked (`challengeCount` stays 0).
  - A challenge refunds rather than counts (the count stays 3).
  - A verify that establishes a session resets the count.
  - A Google-style challenge on a locked email is refused with 429.
- Cross-instance: a route test uses two independently built `ApiRoutes` on one database (lines 92-97), and the repository spec checks the same.

**AC4: audit events and masked logs**
- `LoginLockoutAuditSpec` checks five `auth.login.failed` events, exactly one `auth.lockout` with the raw `identifier`, and no audit row
  on a refused attempt.
- The captured WARN line contains `a***@example.com` and never the full address or the password.
- The only other new log line (`Login attempt {} failed: {}`) logs an exception string from SQL keyed on the hash.

**AC5: the client shows the lockout message, pinned by a seam test**
- `LoginLockoutSeamSpec` drives the real login and verify routes into a lock and compares status, `Retry-After` and body to
  `shared-test-fixtures/auth-lockout/*.json`.
- Both jest tests read the same files. The `login` and `verifyMfa` thunks pass `data.message` through (authSlice lines 85 and 151).
  No global axios interceptor handles 429.

**AC6: CLAUDE.md**
- There are three rows, each stating "driver-proposed and owner-accepted on 2026-12-05". The MAX_FAILURES row also names the
  HEL-837 dependency for register and IP keying.

**AC7: the backend suite is green.** See above.

**Owner rulings**
- Ruling 2 (429 via `TooManyRequests`): followed.
- Ruling 3 (5/900/900, WARN fallback): followed. `parsePositive` WARNs naming the variable.
- Ruling 4 (database-backed): followed.
- Ruling 5 (MFA verify counts; only an established session resets; a challenge refunds): followed.
- Ruling 6 (register untouched): followed.
- Ruling 7 (raw email in audit, masked in logs): followed.

**Grants and RLS**
- V152 has deny-all forced RLS and an explicit GRANT that includes UPDATE.
- `LoginAttemptsGrantsSpec` revokes V38's default privileges before applying V152, so the grant check is not vacuous. The evaluator's
  "drop UPDATE" mutation turned it red.
- `RlsPolicyGuardSpec` was updated for the new table.

**Mutation evidence**
- I read the mutations as claims; together they cover every control decision in the change:
  - Executor M1 and M3-M6 (evidence/green-and-mutations.txt).
  - Evaluator FOR UPDATE and GRANT mutations (evaluation-1.md).
- I did not add my own mutation run. I checked by reading that the one decision not guarded in CI (the dummy bcrypt) is caught only
  by the opt-in harness; see the notes below.

**UI**
- No page, component or style code changed. The diff under `frontend/` is only the two `*.lockout.test.tsx` files.
- The message renders in the existing shared `auth-error` element (LoginPage.tsx line 112), which already shows other server messages.
- The evaluator saw the message live on :5931. With no visual change to judge, I did not start servers.

### Verdict: CONFIRM

### Non-blocking notes
- No CI test guards the D4 dummy bcrypt for Google-only accounts. Removing it would leave every CI test green; only the opt-in
  `LoginTimingMeasurementSpec` turns red. The approved design chose this. A cheap deterministic guard would close the gap, for
  example a bcrypt-call counter seam, or asserting that the Google-only 401 takes at least a substantial fraction of the unknown-email
  401 time.
- There is a narrow race in `admit` (raised by the evaluator). A concurrent `reset` or `cleanupStale` DELETE between the INSERT and
  the `SELECT ... FOR UPDATE` makes `.head` throw, and that one request answers 500. It fails closed. `INSERT ... ON CONFLICT DO UPDATE
  ... RETURNING` would close it.
- A Google sign-in on a locked, MFA-enrolled email still creates a challenge row, and verify then refuses it with 429. The spec
  accepts this explicitly. The PR risk notes should say so, as planned.
- A capped challenge (attempts >= 5) now charges the email throttle without writing an `auth.login.failed` row. This is harmless,
  but it is a small difference from the audit convention.
- `LoginThrottleConfigSpec` asserts the fallback value but not that the WARN names the variable. The code does name it.
