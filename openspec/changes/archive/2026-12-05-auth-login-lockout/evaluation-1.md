## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `fe0f820704c2fccb1676391b6af02f0432e97358` (commits 752cd6a07 red, fe0f82070 implementation) against the
live-resolved base `bbd25d47ccd0b864480308f9146f367f9982568a` (`resolve-review-base.sh`). origin/main has since moved one
commit (c1856b5ec, HEL-1850, e2e-only); V152 is still the next free migration number there (C4 holds).

### Phase 1: Spec Review — PASS

- AC1 (N+1 failures → 429 + Retry-After; correct password refused during cooldown, accepted after): `LoginLockoutRoutesSpec`
  "refuse the attempt after the maximum…" and "accept the correct password again once the cooldown has elapsed", real
  `ApiRoutes`, injected clock. Reproduced live on the lane backend: five 401s then `429`, `retry-after: 900`,
  `{"message":"Too many sign-in attempts. Try again in 15 minutes."}`.
- AC2 (uniform responses/timing): 401 body equality Google-only vs unknown, 429 tuple equality known vs unknown (status,
  Retry-After, body, no cookie). Timing re-measured by me (`HELIO_LOGIN_TIMING=1`, 40 samples/case, every status asserted):
  401 medians 177.36 / 180.98 / 180.92 ms (within 2.1%), 429 medians 3.07 / 2.21 ms (0.86 ms, inside the pre-agreed 1 ms
  floor). Matches the executor's measurements.md shape (186.49 / 190.55 / 189.65; 3.27 / 2.49).
- AC3 (fires on login and mfa/verify; holds across two instances): route specs for both routes; "hold across two
  independently constructed backends on one database"; repository spec cross-instance test.
- AC4 (audit + no full email in logs): `LoginLockoutAuditSpec` asserts exactly one `auth.lockout` with raw identifier,
  5 `auth.login.failed`, no audit row on a refusal, captured WARN contains `a***@example.com` and not the address. All
  WARN lines in my runs show masked form only. The only other new log line (`Login attempt {} failed: {}`) carries an
  exception string from SQL keyed on the sha256 hash, never the email.
- AC5 (client message, seam): `LoginLockoutSeamSpec` drives the real routes under a fixed clock and compares to
  `shared-test-fixtures/auth-lockout/{login,mfa-verify}-locked.json`; the two jest tests read the same files. Live
  check: the login page on :5931 shows "Too many sign-in attempts. Try again in 15 minutes." in its error area.
- AC6 (CLAUDE.md rows, "driver-proposed, owner-accepted 2026-12-05"): present for all three variables.
- AC7 (backend suite green): see Phase 2.
- Owner rulings (C1) honored: email-keyed only, 429 + Retry-After via `ServiceError.TooManyRequests`, 5/900/900 with WARN
  fallback, DB-backed, MFA verify counts, only an established session resets (challenge refunds), register untouched,
  raw email in audit / masked in logs. C3 honored (red evidence committed; I re-ran mutations, below). C4 honored.
- `MfaApiRoutesSpec` change (6th verify after 5 failed codes now `429`, no cookie) is spec-consistent ("further verify
  attempts … including with a valid code, are answered 429"). The challenge's own 5-attempt cap is still covered at
  service level (`MfaServiceSpec` line ~257, no throttle wired).
- Tasks: all ticked, each matches an implemented artifact. No scope creep; no schema/contract change needed (generic
  `{message}` body, `ServiceError`/`ServiceResponse` untouched, HEL-1856 coded contract untouched per design).

### Phase 2: Code Review — PASS

Gates (my own fresh runs, in WORKTREE_PATH):
- `npm run lint` exit 0; `npm run format:check` exit 0; `npm run typecheck` exit 0.
- `npm test` exit 0: root 127 suites / 1288 tests; frontend 1099 suites / 11370 tests. Both lockout jest tests run and
  pass (`npx jest` on the two files: 2 passed).
- `npm --prefix frontend run build` exit 0.
- Backend full suite in 8 shards (`HELIO_TEST_SHARD_INDEX=0..7`, `HELIO_TEST_SHARD_COUNT=8`,
  `nice -n 19 sbt -J-Xmx3g testFull`): every shard exit 0, every hel1468 guard line `failed=0 aborted=0`; 12,055 tests
  succeeded, 0 failed (1195/1318/1305/2018/1687/1451/1643/1438; 8 canceled are pre-existing opt-in cancels).
- Targeted `testOnly` of the 7 new suites + MfaApiRoutesSpec, RlsPolicyGuardSpec, MfaServiceSpec: 230 succeeded,
  1 canceled (the opt-in timing harness, run separately and green).
- `check:scala-quality`, `check:openspec`, `check:no-credential-leak`, `check:schemas`: all clean.

Independent mutations (throwaway detached worktree at fe0f82070 under the lane scratch dir, removed afterwards):
- Drop `FOR UPDATE` in `LoginAttemptRepository.admit`: "never admit more than max attempts under concurrency" goes RED
  (`25 was not equal to 5`). The concurrency guard is real.
- Drop `UPDATE` from V152's GRANT: `LoginAttemptsGrantsSpec` goes RED on 3 of 4 tests (privilege check, real
  privileged-pool admit, RLS-bound visibility). The REVOKE of V38's default privileges before applying V152 makes V152's
  explicit GRANT the sole source, so the spec is a real proof, not the vacuous guard the shared harness would give
  (executor's own M1 history in evidence/green-and-mutations.txt shows the first, vacuous version and why it was fixed).

D2 semantics (read and reasoned against the code):
- `admit` is one `withSystemContext` transaction (`.transactionally`): `INSERT … ON CONFLICT DO NOTHING`,
  `SELECT … FOR UPDATE`, then lock → `Refused(ceil, min 1)` with no write; expired window or past lock → reset; charge,
  lock at `next >= max`. Correct.
- `refund`: `failure_count - 1` on the RHS reads the old value, so the CASE lifts only a lock the refunded charge caused;
  a concurrent failure that genuinely reached max keeps it locked only if the post-refund count is still `>= max`, which
  is exactly "stored count = failures". Missing row no-op, floor 0. Correct.
- `reset` = DELETE on an established session only (login `SessionEstablished`, verify `establishSession` Right). Correct.
- A 429 refusal does no `findByEmail`, no `getPasswordHash`, no bcrypt, no audit, no challenge (`AuthService.login`
  admits before `attemptLogin`). Verify admits before the code check and does not consume challenge attempts.
- D4: the no-hash branch now runs `isBcryptedBounded(DummyHash)`.

Code quality: file lengths all under 400 (largest touched: `RlsPolicyGuardSpec` 384, unchanged class; `Main.scala` 358;
`AuthService.scala` 328 → 348; `MfaService.scala` 264 → 297). No inline FQNs (scala-quality clean). Nullable/Option
collaborators follow the existing DI conventions. No dead code or TODOs. Tests would catch real regressions (mutations
above plus the executor's M3–M6).

### Phase 3: UI Review — PASS

No page code changed; only two jest seam tests were added. Live check on DEV_PORT 5931 (servers via `start-servers.sh` with
the lane DB `helio_hel499`; `assert-phase.sh servers` PASS; stopped with `stop-servers.sh`): after locking an email by
five failed logins, submitting the login form renders "Too many sign-in attempts. Try again in 15 minutes." in the
form's error area (accessibility snapshot, ref `f2e28`, immediately under the Sign in button). Console errors seen were
only the browser's network-status lines for the expected `/api/auth/me` 401 (pre-existing on load) and the expected
`/api/auth/login` 429; no unhandled exception. The MFA verify page was covered by its jest seam test only (not driven
live). Breakpoint sweep not repeated: no layout code changed.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `LoginAttemptRepository.admit` (`LoginAttemptRepository.scala:27-28`): `INSERT … ON CONFLICT DO NOTHING` does not lock an
  existing row, so if a concurrent `reset` (same-email session) or the tick's `cleanupStale` deletes and commits that row
  between the INSERT and the `SELECT … FOR UPDATE`, `.head` throws and that one login answers 500 (fails closed, never
  bypasses). Narrow and transient; an `INSERT … ON CONFLICT (email_key) DO UPDATE SET email_key = EXCLUDED.email_key
  RETURNING …` (or `headOption` with a retry) would close it.
- A `refund` landing after another request reset an expired window decrements the new window's count by one
  (under-count of one failure). Edge-case only; acceptable.
- The 429 medians differ by ~0.8 ms in the same direction in both the executor's and my run (locked existing slower).
  By construction the refusal path does no account lookup, so this is likely a sample-ordering effect (case 4 always runs
  right after the bcrypt-heavy case 3); randomizing case order per round would make the measurement cleaner.
- The scheduler-tick `cleanupStale` call has no scheduler-level test (the repository method itself is tested).
- Process note for transparency: while confirming the two concurrent sbt shard JVMs carried the right shard index, I read
  `/proc/<pid>/environ` filtered to `HELIO_TEST_SHARD_INDEX` only; no other variable was printed.
