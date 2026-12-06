## Standing Constraints

- [C1] HEL-1861 guard (CapabilityTokenNoLogSinkSpec) assertions stay byte-for-byte unchanged; its forced OAuth callback request gains a well-formed binding cookie; no callback-local handleExceptions
- [C2] An unexpected SameSite probe result (None cookie not sent) is a finding to escalate, never a skip

## 1. Tests first (red, committed as .txt before implementation code)

- [x] 1.0 Seam evidence at HEAD: through the full `ApiRoutes` tree, a signed-out `POST /api/auth/google/start` with the CSRF header answers the status the old backend gives (expected 401 via `authenticate`); record the transcript in `.concertino/runs/HEL-1857/evidence/` and cite that measured status in the 1.5 mocks
- [x] 1.1 New assertion-red spec file (compiles today; observes the token exchange only via `GoogleOAuthRoutesSupport`): no-cookie and other-start-cookie callbacks are 400 with no exchange and no session cookie; `POST /api/auth/google/start` answers 200 `{authorizationUrl}` with S256 challenge, `no-store`, binding cookie; through the full `ApiRoutes` tree, a start carrying `helio_session` without the CSRF header is refused; legacy GET sets the cookie and challenge; commit red .txt
- [x] 1.2 Same assertion-red file: binding cookie attributes for `CookieConfig(secure=true)` (HttpOnly, Secure, SameSite=None, Max-Age=300, Path=/api/auth/google) and `secure=false` (Lax); red run committed
- [x] 1.3 Separate signature-change spec file: challenge equals base64url-nopad SHA-256 of the stored verifier; token exchange receives that verifier; every route-completed outcome (success, MFA, 400s, 403/409, 502, route 500) clears the cookie; commit compile-red .txt
- [x] 1.4 Separate repository spec file: wrong binding deletes nothing and the state stays usable; right binding returns the verifier once; NULL-binding legacy row refused; commit compile-red .txt
- [x] 1.5 Frontend red (mock the new `features/auth/utils/navigateTo.ts` helper with `jest.mock`): `LoginPage`/`RegisterPage` Google button calls the start service and navigates to the exact mocked `authorizationUrl`; the measured 1.0 status (401), a 500, a network error and a malformed body each fall back to `${API_BASE_URL}/api/auth/google`; an `httpClient` interceptor test shows a 401 on `/api/auth/google/start` neither clears auth nor navigates to `/login`; no second request while pending; pending cleared on `pageshow` `persisted`; commit red .txt

### Backend

- [x] 2.1 Add `V153__oauth_states_binding_and_pkce.sql` (nullable `binding_hash`, `code_verifier`; V105-style header); verify Flyway migrates the lane DB
- [x] 2.2 `OAuthStateStore`/`OAuthStateRepository`: `issue()` yields state + binding nonce + verifier, stores hash and verifier; `validateAndConsume(state, bindingHash)` is one `DELETE ... RETURNING code_verifier`, a NULL verifier mapping to `None` (never `Some(null)`); verify 1.4 green
- [x] 2.3 Update `AuthService` delegation and its test support doubles; verify compile and existing `AuthService*` specs green
- [x] 2.4 Add `OAuthBindingCookie` (issue/clear, same Path/Secure/SameSite) beside `SessionCookies`; verify 1.2 green
- [x] 2.5 `OAuthRoutes`: `POST google/start` (JSON, `no-store`, cookie) and legacy GET share issuance + S256 challenge; callback binds, clears the cookie on every route-completed outcome, no local `handleExceptions`; `exchangeCodeForTokenImpl(code, codeVerifier)` sends `code_verifier`; verify 1.1-1.3 green
- [x] 2.6 Add `schemas/auth/google-oauth-start-response.schema.json` and its JSON protocol; verify the schema-drift check passes
- [x] 2.7 Update every existing `exchangeCodeForTokenImpl` override and callback test to carry the binding cookie; verify `GoogleOAuthRoutes*`, `LogSafeUriSpec`, `PublicRouteOwnerIdLeakApiSpec`, `RlsPolicyGuardSpec`, `OAuthStateRepositorySpec` green
- [x] 2.8 `CapabilityTokenNoLogSinkSpec`: the forced `/api/auth/google/callback?...state=<canary>%00` request gains a well-formed binding cookie and the nonce joins `canaries`; assertions unchanged (C1); verify green and that the handler-line assertion at :187 still fires
- [x] 2.9 Folded nit: correct the `LoginThrottle.lockoutMessage` doc comment (Retry-After exposed since HEL-1990); verify by the diff
- [x] 2.10 Folded nit: `CorsExposeApiBase.newRoutes` default `RateLimitConfig(120, 60)`; verify both CorsExpose specs green, also with `RATE_LIMIT_REQUESTS_PER_WINDOW=3` exported for that one run

### Frontend

- [x] 3.1 `authService.startGoogleSignIn()` (POST via `httpClient`), `navigateTo.ts` helper, `LoginPage`/`RegisterPage` handlers (stash return path, call, navigate, any-failure fallback to the legacy GET, pending + `pageshow` reset), `httpClient.ts` 401 exemption for `/api/auth/google/start`; verify 1.5 green
- [x] 3.2 Add `startGoogleSignIn` to the factory `jest.mock`s of `authService` in `LoginPage.test.tsx`, `RegisterPage.test.tsx`, `LoginPage.lockout.test.tsx`, `authErrors.seam.test.tsx` and `app/connectMcpReturnTo.test.tsx` (plus any other factory mock a grep finds); verify them, `OAuthCallbackPage.test.tsx` and `authErrorCodes` tests green

### Tests

- [x] 4.1 Mutations, each turning a named test red, recorded in evidence: drop the binding predicate; consume by state alone then compare binding (1.4 must catch); drop the cookie clear; drop `code_challenge`; send no `code_verifier`; set the cookie on start without `SameSite`/`Secure` from config; frontend: navigate to the legacy URL instead of `authorizationUrl`, drop the any-failure fallback (or key it on 404/405 only, which the 401 test must catch), drop the interceptor exemption, drop the pending guard, drop the `pageshow` reset
- [x] 4.2 SameSite probe per design D4 (Set-Cookie on a credentialed cross-site fetch response, route-test attribute string, sub-path fetch, server-side positive control, https fallback, C2); script and raw output in `.concertino/runs/HEL-1857/evidence/`
- [x] 4.3 Backend auth shards (`com.helio.api.routes.auth.*`, `com.helio.services.auth.*`, `com.helio.infrastructure.persistence.auth.*`, CorsExpose specs, `CapabilityTokenNoLogSinkSpec`) green with `nice -n 19 sbt -J-Xmx3g`; e2e specs that click the Google button or stub the callback (incl. `auth-cookie-migration.spec.ts`) green on the lane DB
- [x] 4.4 No file this change creates or grows exceeds ~400 lines; verify with `wc -l` on the diff's files
