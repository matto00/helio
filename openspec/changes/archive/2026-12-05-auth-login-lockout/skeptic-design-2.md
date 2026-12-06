## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD bbd25d47ccd0b864480308f9146f367f9982568a (branch feature/auth-login-lockout-throttle/HEL-499, includes HEL-1856; change dir untracked). Spawn-cwd guard: READY.

### What I verified (with evidence)

Design.md Context claims, each checked against the code on this branch:

- `AuthService.login` (services/auth/AuthService.scala:161-189): unknown email runs `isBcryptedBounded(DummyHash)` (l.168); `getPasswordHash -> None` returns `Unauthorized()` with no bcrypt (l.172-175); wrong password `Unauthorized()`; correct goes to `finishLogin` (l.176-181). Failures call `auditFailedLogin(req.email)`. `req.email` is normalized by `RequestValidation.validateLoginRequest` (api/http/RequestValidation.scala:26-27), and D5 now says so. CONFIRMED.
- File length 328 lines (`wc -l`). CONFIRMED.
- `MfaService.verifyLogin` (services/auth/MfaService.scala:140-152): challenge lookup with `attempts < MaxAttempts` and expiry; failures audit `auth.login.failed {userId}` (l.181-190). The challenge carries only `userId`, so admitting on "that user's email" needs a `userRepo.findById` call. MfaService already holds `userRepo`, so this can be implemented. CONFIRMED.
- `ServiceError.TooManyRequests(retryAfterSeconds, reason)` (services/ServiceError.scala:81) and `ServiceResponse.completeError` sending `Retry-After` plus `ErrorResponse(e.message)` (api/routes/ServiceResponse.scala:79-82). CONFIRMED.
- `PipelineSchedulerService` tick cleanup (`cleanupOldWindows` with `recover`, l.126-131). CONFIRMED. The existing shape logs at `error`, not WARN; this is cosmetic.
- `DbContext.withSystemContext` = `privilegedDb.run(action.transactionally)` (DbContext.scala:63-64), so D2's single-transaction admit is real. CONFIRMED.
- `domain.util.Clock` / `SystemClock` exist (domain/util/Clock.scala:9,14). CONFIRMED. AuthService/MfaService use `Instant.now()` today, so the throttle needs the clock injected. D3 says this.
- CORS: `corsSettings = CorsSettings.defaultSettings` (ApiRoutesServiceWiring.scala:310), with no exposed headers. CONFIRMED.
- Wiring: `new MfaService(...)` and `new AuthService(...)` at ApiRoutesCoreWiring.scala:221,231. CONFIRMED.
- HEL-1856 paragraph: `AuthRefusal(kind, code, message)` (services/auth/AuthRefusal.scala), fixtures `shared-test-fixtures/auth-errors/` hold only Google/register cases (4 files). The `login` thunk (features/auth/state/authSlice.ts:85-86) and the `verifyMfa` thunk (l.151-152) still surface `data.message`. Only `register` and `handleOAuthCallback` read `code`. The no-hash branch still has no bcrypt. CONFIRMED.
- `ProductTelemetryDbHarness` migrates as a `NOSUPERUSER NOBYPASSRLS` role with no hand grants (testsupport/ProductTelemetryDbHarness.scala:60-68). `PipelineRootWriteGrantsSpec` uses `has_table_privilege` on it. CONFIRMED.
- Existing auth service/route code has no log line carrying an email or identifier (grep of services/auth and api/routes/auth for log calls mentioning email/identifier: 0 hits). So the "logs never carry a full email" AC depends only on the new lockout WARN, which D5 masks.

Round-1 change requests, checked for real resolution:

1. CR1 (timing): resolved. D4 now measures five cases, including locked existing vs locked unknown (429). The 401 cases use a fresh email or account per sample, with the throttle wired at production defaults. That keeps the admission write inside the timed path and stops 401s from turning into 429s. Every sampled status is asserted. Counts, median and p90 are recorded before and after the fix, and the red (case 3 lower before the fix) is named. Spec "Locked emails are refused alike" and task 4.6 match.
2. CR2 (vacuous grant check): resolved. The check is pinned to `ProductTelemetryDbHarness` with `has_table_privilege` x4, `pg_policies`, `relforcerowsecurity` and the named mutation "drop UPDATE from the GRANT". Hand-granting fixtures are explicitly excluded. Task 4.8 matches.
3. CR3 (seam coverage): resolved. D7 and task 4.7 write `login-locked.json` and `mfa-verify-locked.json`, each `{status, retryAfter, body}` from the real routes. There is a frontend test per page. D7 states that the header is pinned at the seam even though the browser does not read it.
4. CR4 (Google + MFA contradiction): resolved. Goals/Non-Goals and the first Risk bullet now say that Google sign-in stays available only without MFA. A spec scenario covers "A Google-initiated MFA challenge on a locked email" (429 at verify), and task 4.4 covers it.

Round-1 non-blocking notes: also addressed. These covered the singular "1 minute" (spec and D7), the normalized identifier (D5), hash-as-obfuscation (D1), two independently constructed instances (task 4.5), `cleanDb` plus per-whole-spec counting (Risks, task 4.8) and the injected Clock (D3).

Fresh design judgment:

- D2 admit/charge/refund: I re-walked the cases. Count=4 with a correct password and MFA leads to admit (5, locked), then challenge, then refund (4, unlocked). The verify step admits again, so the count reaches 5 and locks on failure or resets on session. This matches both spec requirements, "Only an established session resets" and "challenge neither resets nor counts". In the worst concurrent interleaving (a refund racing a concurrent failure that hit max), the lock is cleared and one extra attempt is admitted. That is bounded and not a security defect.
- D3: admission before `findByEmail` means a refused attempt is one identical DB transaction for known and unknown emails. That makes the 429 uniformity structural, and the D4 measurement covers it.
- Scope: every AC traces to a task. Login/verify 429 is covered by 4.1 and 4.4, uniformity by 4.2 and 4.6, cross-instance by 4.5, audit/log by 4.5, client seam by 3.1 and 4.7, env docs by 4.9 and the green suite by 4.9. Register, IP keying and CAPTCHA are excluded per the rulings. No scope drift found.
- No placeholders: the V number is deliberately deferred to the final gate, with a concrete procedure (C4).

### Verdict: CONFIRM

### Non-blocking notes

- Audit of refused (429) attempts is unspecified. The spec says `auth.login.failed` is recorded "for each failed attempt as today", and D2 says a refusal does "no write". State explicitly whether a 429 refusal writes `auth.login.failed`; either choice keeps timing uniform. Recommendation: no audit row per refusal (bounded audit growth under attack), stated in the PR.
- Whether a refused verify increments the MFA challenge's own `attempts` is unspecified. Either choice is harmless; pick one and test it.
- The seam spec (4.7) must run the real routes with a fixed `Clock`, or `retryAfter` (and possibly "15 minutes") can flake between 899 and 900 against the committed fixture.
- Ruling 5 says "a locked email gets 429 before any challenge is issued". The OAuth path still creates a challenge row that then fails at verify. The outcome is still blocked and the design states this, but the PR risk notes should name it, since the wording reads more absolute than the behavior.
- `cleanupStale` WARN vs the existing `log.error` shape: match whichever the executor copies, but be consistent.
