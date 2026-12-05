## 0. Order

- [x] 0.1 Do group 4's red tests FIRST, run them red against unchanged code, commit the red output as `.txt`, then groups 1-3 (C12)

### Backend

## 1. Backend

- [x] 1.1 Add `AuthErrorResponse(message, code)` + `jsonFormat2` in `AuthProtocol.scala`; `AuthRefusal` + kind enum + the four code/message constants under `services/auth` (D1, D2)
- [x] 1.2 Add `schemas/auth/auth-error-response.schema.json` (required message+code, four-code enum, no extra props) (D1)
- [x] 1.3 `completeOAuth` returns `Either[AuthRefusal, LoginOutcome]`; add `ServiceError.AuthRefused` + exhaustive `ServiceResponse` mapping (D2)
- [x] 1.4 `completeOAuth`: verified-and-has-email gate before any repository call; delete the synthetic email path; fix its doc comment (D3)
- [x] 1.5 New `GoogleSignInResolver` (D3-D5) called by `completeOAuth`: google_id, then email lookup; branch on the found row's googleId (password vs other Google), never link or write (D4)
- [x] 1.6 Split `upsertGoogleUser` into returning-update and new-insert so the google_id lookup is not repeated (D4)
- [x] 1.7 Recover 23505 on the insert: re-resolve once, one full retry if nothing found, never 500 on a resolvable race (D5)
- [x] 1.8 `OAuthRoutes`: complete `Left` with its status and `AuthErrorResponse`, no cookie (D2)
- [x] 1.9 `register`: EMAIL_REGISTERED_WITH_GOOGLE 409 when the existing user has a google_id (also in the 23505 recover); plain conflict otherwise; widen `isUniqueViolation` to `private[auth]` (D6)
- [x] 1.10 Audit refused Google sign-ins as `auth.login.failed` with `reason` (D7)

### Frontend

## 2. Frontend

- [x] 2.1 `handleOAuthCallback`: reject with the body `code` for the three Google codes, else the existing generic value (D8)
- [x] 2.2 `OAuthCallbackPage`: map the rejection to the four `/login?error=` values (D8)
- [x] 2.3 `LoginPage`: one distinct message per error value; unknown value shows nothing (D8)
- [x] 2.4 `register` thunk: rejectValue `{message, code?}`; update every consumer of that rejectValue (D8)
- [x] 2.5 `RegisterPage`: Google-hint message for `EMAIL_REGISTERED_WITH_GOOGLE`; else `formatAuthError(message)` unchanged (D8)

## 3. Docs

- [x] 3.1 CLAUDE.md `HELIO_OWNER_EMAILS` row: add that an unverified Google sign-in is refused outright (HEL-1856)

### Tests

## 4. Tests

- [x] 4.1 New route spec: unverified new Google sign-in → 403 GOOGLE_EMAIL_UNVERIFIED, no Set-Cookie, live DB: no users row for email or google_id
- [x] 4.2 Route: absent `email_verified` → 403, no row; no-email profile → 403, no `google:%@helio.invalid` row
- [x] 4.3 Route: returning google_id user with an unverified profile → 403, avatar_url and tier unchanged in DB, no session row
- [x] 4.4 Route: verified sign-in on a password account (case-variant email) → 409 EMAIL_REGISTERED_WITH_PASSWORD; one row; google_id/password_hash unchanged
- [x] 4.5 Route: verified sign-in on an email held by another google_id → 409 EMAIL_REGISTERED_WITH_OTHER_GOOGLE; row unchanged
- [x] 4.6 Service, via a UserRepository subclass whose insert writes the competing row first (D5): 23505 race re-resolves (same sub → returning login; password row → 409; other Google row → 409), never fails
- [x] 4.7 Route: register on a Google account's email (case variant) → 409 EMAIL_REGISTERED_WITH_GOOGLE; password duplicate keeps the plain body
- [x] 4.8 Apply design D10 (incl. the Either unwrap bullet)'s dispositions to existing tests exactly as listed; change no other existing assertion
- [x] 4.9 Backend seam spec: real routes write exactly `shared-test-fixtures/auth-errors/*.json` (four), each validates against the schema
- [x] 4.10 Frontend seam tests: OAuthCallbackPage, LoginPage, RegisterPage driven by the same fixtures; each distinct message asserted
- [x] 4.11 Record a mutation per new guard (gate removed, email branch removed, other-Google branch removed, recover removed, refusal audit removed, client code mapping removed) showing red
- [x] 4.12 Route, `withAudit = true`: each of the three Google refusals writes exactly one `auth.login.failed` row (null actor, `{identifier, reason}`), no register/login row, no token or sub (live `audit_events`)

## 5. Delivery

- [ ] 5.1 PR body: plain lock-out statement (Google-only accounts with no verified email at sign-in time) plus the synthetic-subset count query, NOT run
