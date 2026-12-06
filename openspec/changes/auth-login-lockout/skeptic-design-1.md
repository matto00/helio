## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD fa79bf151b2c6851fda372d2024aa8f20d5b8e6b (branch feature/auth-login-lockout-throttle/HEL-499; change dir untracked).

### What I verified (with evidence)

Design.md "Context" claims, each checked against the code on this branch:

- `AuthService.login` (services/auth/AuthService.scala:153-180): unknown email runs `isBcryptedBounded(DummyHash)` (l.160); `getPasswordHash -> None` returns `Unauthorized()` with no bcrypt (l.165-167): the timing gap is real; failures call `auditFailedLogin(req.email)` (l.186-187). CONFIRMED. Note: `req.email` is already normalized by `RequestValidation.validateLoginRequest` (api/http/RequestValidation.scala:26-27), so the existing `identifier` is the normalized email, not "as submitted" (see notes).
- `MfaService.verifyLogin` (services/auth/MfaService.scala:140-152): challenge lookup, `MaxAttempts = 5`, TTL 300 s, failures audit `auth.login.failed` `{userId}` (l.183). CONFIRMED.
- `ServiceError.TooManyRequests(retryAfterSeconds, reason)` (services/ServiceError.scala:75) and `ServiceResponse.completeError` sending `Retry-After` + `ErrorResponse(message)` (api/routes/ServiceResponse.scala:76-80). Both login and mfa/verify routes go through `ServiceResponse.runWith` (AuthRoutes.scala:57, MfaRoutes.scala:40), so a `Left(TooManyRequests)` reaches the wire as 429 + header. CONFIRMED.
- V105 shape: deny-all policy, ENABLE + FORCE, explicit `GRANT SELECT, INSERT, DELETE ... TO helio_privileged` (no UPDATE). CONFIRMED; D1's added UPDATE is required (`SELECT ... FOR UPDATE` and `UPDATE` both need it).
- `PipelineRunGuardRepository.cleanupOldWindows` on `PipelineSchedulerService.tick` with `recover` (PipelineSchedulerService.scala:126-131). CONFIRMED.
- `DbContext.withSystemContext` runs `action.transactionally` on the privileged pool (DbContext.scala:63-64), so D2's INSERT ON CONFLICT DO NOTHING + SELECT FOR UPDATE + UPDATE is one transaction and serializes concurrent admits on the row lock. CONFIRMED.
- CORS (`ApiRoutesServiceWiring.scala:310-312`): no `withExposedHeaders`, so cross-origin JS cannot read `Retry-After`. CONFIRMED. No global axios 429 interceptor exists (grep of frontend/src for 429).
- `authSlice` login/verifyMfa thunks pass `err.response.data.message` through (state/authSlice.ts:84-87, 140-143). CONFIRMED.
- `AskSeamSpec` pattern exists. Wiring site is `ApiRoutesCoreWiring.scala:221,231` (design says "ApiRoutes wiring"; fine).

Design judgment:

- D2 charge-then-refund: sound. Lock check precedes window check; the row lock serializes admits, so at most `max` attempts are ever admitted per window; refund on challenge keeps the stored count equal to failures; reset only on session. I walked the concurrency cases (concurrent challenge + failure, refund after window reset): the worst outcomes are a 1-off undercount after a window rollover and a possibly spurious `auth.lockout` audit, neither a security defect.
- D3: admission before `findByEmail` means a refused request does no lookup and no bcrypt for known and unknown emails alike. Uniform 429 body/headers follow from one builder keyed only on config and lock time. MFA admission after challenge resolution keeps the unknown/expired/capped-challenge 401 uniform. Sound.
- D7 message-not-header: technically correct (CORS exposes nothing); see CR3 for the AC wording.
- RLS: correct plan (privileged pool, deny-all, explicit grant incl. UPDATE), but the proof plan is vacuous as written (CR2).

### Verdict: REFUTE

### Change Requests

1. **D4 / task 4.6: the timing measurement misses one AC case and can pass vacuously.**
   (a) The AC requires timing proven by measurement for "locked existing account" vs "locked unknown email" too; D4 replaces that with an argument ("Refusal does no bcrypt in any case, so it is uniform"), contradicting its own "Proof is a measurement, not an argument". Add a fourth/fifth measured case: 429 latency for a locked existing email vs a locked unknown email, same sample count and 5% median criterion.
   (b) With the throttle wired, 40 samples per email lock after 5, and every later sample is a fast 429 for all three cases, so "medians within 5%" would pass while measuring nothing. The design must say how the 401 cases stay 401 (throttle disabled / `AUTH_LOGIN_MAX_FAILURES` raised for the 401 runs, or a fresh email/account per sample) and the harness must assert every sampled response's status (401 for the failure cases, 429 for the locked cases), recording the counts in measurements.md.

2. **Risk "RLS never runs in dev/CI" / task 4.8: the catalog check as planned cannot fail.** Several test fixtures run `GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged` (e.g. testsupport/PatchSetPreviewServiceSupport.scala:111, `TwoUserRlsApiFixture`), so a `role_table_grants` check in such a DB passes even with no GRANT in the migration. Specify that the check runs on `ProductTelemetryDbHarness` (migrations alone, NOSUPERUSER NOBYPASSRLS, no hand grants), as `PipelineRootWriteGrantsSpec` does, asserting `has_table_privilege('helio_privileged','login_attempts', X)` for SELECT, INSERT, UPDATE and DELETE plus the deny-all policy and `relforcerowsecurity`; and show it red by a named mutation (drop UPDATE from the GRANT).

3. **D7 / task 4.7: the seam does not cover what the AC names.** The AC says the pages are "pinned by a seam test against the real backend 429 body and header", and both pages are in scope. Task 4.7 writes only `login-locked.json`, body only. Revise: the seam spec writes the status, the `Retry-After` header and the body from the real `/api/auth/login` route AND from the real `/api/auth/mfa/verify` route (e.g. `mfa-verify-locked.json`), asserts each equals the route output, and `MfaVerifyPage.lockout.test.tsx` reads the verify fixture. Keep D7's no-header-read client choice, and state in the design that the header is pinned at the seam even though the browser does not read it.

4. **Contradiction: "a locked user may still sign in with Google" is false for MFA-enrolled Google accounts.** D3 throttles `MfaService.verifyLogin` on the challenge user's email whatever the primary auth was, and `completeOAuth` issues an MFA challenge through the same `finishLogin` (AuthService.scala:215-222, 260-266). So an attacker who locks the email of a Google + MFA user blocks that user's Google sign-in at the verify step for the cooldown. That behavior follows the owner rulings, but the Goals/Non-Goals and the first Risk bullet ("Google sign-in stays available") state the opposite. Correct both, add a spec scenario for an OAuth-initiated challenge on a locked email (429 at verify), and carry the corrected statement into the PR's risk notes.

### Non-blocking notes

- `"Try again in 1 minutes."` when N = 1; consider singular, but the spec text fixes "N minutes", so change both or neither.
- D5 says `identifier` is the "raw email as submitted", but `auditFailedLogin` gets the normalized email today; mirror that (normalized) and say so.
- D1: unsalted sha256 of a low-entropy email can be reversed by guessing; acceptable as obfuscation (the raw email is in the audit store anyway), but do not describe it as protection.
- Every unknown-email attempt inserts a row; growth is bounded by request rate and the tick cleanup. Note it in the PR alongside HEL-837.
- Task 4.5: build two independently constructed `LoginThrottle` + `LoginAttemptRepository` instances (not one shared object behind two `AuthService`s), or the test proves nothing about cross-instance state.
- Embedded-DB route specs reuse fixed emails across test cases (`nobody@example.com`, `wrong@example.com` in ApiRoutesLoginOwnershipSpec) and `cleanDb()` will not clear `login_attempts` unless it is added. The 4.8 grep should count failures per email across the whole spec, not per test, or `cleanDb` should clear the new table.
- Task 4.1's "injected clock or 1-second config": prefer the existing `Clock`/`SystemClock` injection so the window-expiry scenario is deterministic.
