## Standing Constraints

- [C1] `google_sheets_grant_states.user_id` is `ON DELETE CASCADE`; add `docs/user-reference-inventory.md` rows for both new FKs to `users` (`V119OwnerFkMigrationSpec`).
- [C2] Token replacement order is insert -> repoint -> delete old (refresh_credential_id cascades: deleting first would drop the grant).
- [C3] `sessionRedirectIdentity` wraps only the exact callback path, never a wider prefix.
- [C4] A Google response parse failure maps to a fixed error message; no exception or log line may carry response text.
- [C5] The callback answers a fixed `503` JSON (no redirect, no state consumed) when `HELIO_APP_URL` is unset.

### Backend

## 1. Backend: schema and persistence

- [x] 1.1 Re-check `git ls-tree origin/main backend/src/main/resources/db/migration/`; write V165 (grant states + grants, owner RLS USING + WITH CHECK, ENABLE + FORCE)
- [x] 1.2 `GoogleSheetsGrantStateRepository`: issue (prune the user's expired rows), atomic user-bound consume
- [x] 1.3 `GoogleSheetsGrantRepository`: every mutation one `withUserContext` txn locking the grant row FOR UPDATE first (D5a)
- [x] 1.4 Add both tables to `RlsPolicyGuardSpec.rlsTables`

## 2. Backend: Google token client and provider

- [x] 2.1 `GoogleTokenClient` with `tokenEndpoint`, `exchangeCodeImpl`, `refreshImpl` hooks; redacted `GoogleTokenGrant`
- [x] 2.2 Scope check (read-only required, allowlist) and refresh-token presence check
- [x] 2.3 `GoogleSheetsTokenProvider.accessTokenFor` with injected `Clock`, 60 s skew, `invalid_grant` handling

## 3. Backend: routes and wiring

- [x] 3.1 `GoogleSheetsOAuthRoutes`: start, callback (302 + no-store + no-referrer), status, disconnect
- [x] 3.2 Optional `GOOGLE_SHEETS_REDIRECT_URI` config; 503 `GOOGLE_SHEETS_UNAVAILABLE` when unconfigured
- [x] 3.3 `AuthDirectives.sessionRedirectIdentity` (cookie only; stale -> None; lookup failure distinct) (D2a)
- [x] 3.4 Mount start/status/disconnect under `authenticate` (start refuses PAT 403), callback in the public tree; split any file grown past ~400 lines

## 4. Docs

- [x] 4.1 `helio-env-vars` skill: `GOOGLE_SHEETS_REDIRECT_URI`; note CD does not set it yet
- [x] 4.2 `helio-api-contract` skill: own section for the four routes
- [x] 4.3 Connectors README: correct the Sheets worked example; note `google-sheets:` credential names
- [x] 4.4 PR body draft: owner deploy steps (redirect URI, consent-screen scope, sensitive-scope verification, CD flag)

### Tests

## 5. Tests (red first, committed as .txt before implementation)

- [x] 5.1 Route spec: start URL scope/params exact, 401 signed out, 503 unconfigured
- [x] 5.2 Callback spec: success stores encrypted rows, other-user state, replay, expiry, access_denied, scope_not_granted, no_refresh_token, signed_out; Google not called on a bad state
- [x] 5.3 `GoogleTokenClient` spec against a local stub server: form fields (grant_type, code_verifier, client_secret, redirect_uri, refresh_token)
- [x] 5.4 Provider spec: valid token no call, expired refreshes and stores, rotated refresh token, `invalid_grant` removes grant
- [x] 5.5 RLS spec for both tables with `RlsTestRoleGrants` under a non-bypass role
- [x] 5.6 Redaction spec: stub token values absent from every response body, header and captured log line
- [x] 5.8 Concurrency spec: two refreshes, and refresh + re-grant, at once leave only referenced `google-sheets:*` rows; none after disconnect
- [x] 5.9 Callback identity spec: no cookie, stale cookie -> 302 signed_out (no 401, state not consumed); PAT on start -> 403
- [x] 5.7 Login regression: login consent URL still exactly `openid email profile`; existing OAuth specs pass
