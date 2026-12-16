## Standing Constraints

None recorded yet.

### 1. Backend

- [x] 1.1 Red first: commit failing specs' raw output (register sends a link; confirm; beta gate; allowlisted never owner) as `.txt` under `evidence/`
- [x] 1.2 Migration V160 (re-check `origin/main`): `users.email_verified_at` + Google backfill; `email_link_tokens` with FORCE RLS deny-all and GRANT (D1)
- [x] 1.3 `User.emailVerifiedAt`, `UserRepository` column, `insertGoogleUser` sets it, a returning Google sign-in repairs NULL, password insert leaves it NULL
- [x] 1.4 `EmailLinkPurpose`, raw-token generator and `EmailLinkTokenRepository` issue/confirmSent/discard/consume, users row locked first (D2)
- [x] 1.5 `AppOrigin` config from `HELIO_APP_URL` and `EmailLinkDelivery`; injectable into `ApiRoutes`; sender moved to core wiring; typed `Rejected`/`Unknown` send failures (D4, D5, D11)
- [x] 1.6 `EmailVerificationService`: start-on-register, send with a 12 s deadline, confirm, status, welcome; fixed-text messages in their own file (D3, D4, D8)
- [x] 1.7 Wire `AuthService.register` and `completeOAuth(wasCreated)`; keep `AuthService.scala` under 400 lines
- [x] 1.8 `EmailVerificationRoutes`: public confirm, session-only send (the PAT refusal is route-level, depends only on the credential type and reads nothing, so it is not a `ServiceError.Forbidden` producer and needs no `ExistenceNotLeakedRows` entry; `MfaService.requireSession` is not reused because it returns a `ServiceError` with MFA wording); audit events (`auth.email_verification.sent`, written once the provider's answer is known, and `auth.email_verified`) consistent with auth ones
- [x] 1.9 `UserResponse.emailVerification` through `UserResponseAssembler` on every user-returning route (D7)
- [x] 1.10 Beta gate `EMAIL_UNVERIFIED` in `BetaAccessService` and routes (D9)
- [x] 1.11 `HELIO_APP_URL` in `cd-backend.yml` and `infra/deploy-backend.sh`; `CLAUDE.md` variable and endpoint rows; `docs/` where email is described
- [x] 1.12 `scripts/e2e-backend.sh` blanks `HELIO_APP_URL`
- [x] 1.13 JSON schemas in `schemas/auth/` for confirm request/response, error codes and the user field; fixtures in `shared-test-fixtures/email-verification/`

### 2. Frontend

- [x] 2.1 User type, service, `refreshCurrentUser`, `useSendVerificationLink` (D10)
- [x] 2.2 `EmailVerificationBanner` as a shell row at desktop and phone widths, dismissible until reload
- [x] 2.3 `VerifyEmailPage` with every state, fragment stripped, POST only on the button; route in `AppRoutes`
- [x] 2.4 `Referrer-Policy: no-referrer` for `/verify-email` in `firebase.json`, the shell routing plugin and the page's referrer meta; `navigateFallbackDenylist` entry (D5)
- [x] 2.5 Settings beta section unverified state; landing beta button message for `403`

### 3. Tests

- [x] 3.1 Repository: expiry by DB clock, single use, concurrent confirm, supersede only after an accepted send, discard, limits, cross-purpose, changed email, two live links confirmed at once
- [x] 3.2 RLS: `RlsPolicyGuardSpec` entry and a NOBYPASSRLS spec for app-role denial and privileged-role grants, `users` update included
- [x] 3.3 Migration spec: existing password (beta) and Google rows before V160 keep tier and get the right state; a later NULL Google row is repaired on sign-in
- [x] 3.4 Routes on the real tree with a fake sender: register, send (204/403 PAT/409/429/502/503), confirm codes, never-answering sender, hostile display name, forged Host, CSRF, seam fixtures
- [x] 3.5 Owner allowlist: not owner before verify, after verify, or after a later login; a mutation that grants it turns the test red
- [x] 3.6 Token log-sink guard covers register, send, confirm (success, refusal, exception, malformed body holding a token, no echo) and a failing sender
- [x] 3.7 Welcome: exactly one for confirm and for Google creation, none on refusal or return sign-in; unverified users get nothing else
- [x] 3.8 Jest: banner, page, hook, Settings, landing, header and `pwaConfig` config, all reading the shared fixtures
- [x] 3.9 E2E: `registerUser` marks verified unless opted out; new specs for banner, page states, no-Referer proof and beta gate at 390 and 1280 px, light and dark
- [x] 3.10 Full gates: backend shards, jest, lint, typecheck, format, schema drift, the e2e specs touching auth, shell layout and Settings
