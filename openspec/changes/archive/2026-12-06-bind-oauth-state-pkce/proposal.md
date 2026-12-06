## Why

The Google OAuth `state` is a global, unbound database row: any browser holding a valid `state` and `code` can
complete the callback. An attacker can start a flow, stop before the callback, and send the callback link to a
victim, who is then signed into the attacker's account (login CSRF). The Google leg also has no PKCE, so an
intercepted authorization code is redeemable on its own.

## What Changes

- New `POST /api/auth/google/start`: the SPA starts Google sign-in with a credentialed request that issues the
  state, sets a short-lived (300 s) HttpOnly binding cookie holding a random nonce, and returns the Google URL; the
  SPA then navigates there. The state row stores only the nonce's SHA-256 hash. Creating the cookie from an SPA
  request keeps it in the same cookie partition as `helio_session`. The legacy `GET /api/auth/google` redirect stays
  for cached old bundles and binds the same way.
- The callback consumes the state only when the presented binding cookie's hash matches the row; a missing or
  wrong cookie gets the existing `400 Invalid or missing OAuth state parameter`, before any code exchange. The
  callback always clears the binding cookie.
- PKCE S256: the kickoff stores a random `code_verifier` with the state and sends `code_challenge` +
  `code_challenge_method=S256` to Google; the token exchange sends the `code_verifier`.
- Flyway migration adds the two columns to `oauth_states`.
- Folded nits (HEL-1990 owner ruling): correct the `LoginThrottle.lockoutMessage` comment; pin
  `RateLimitConfig(120, 60)` in `CorsExposeApiBase.newRoutes`.
- No new user-visible copy: a refused callback lands on the existing "Google sign-in failed. Please try again."

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `google-oauth-login`: the state is bound to the initiating browser, and the Google leg uses PKCE S256.

## Non-goals

- No change to HEL-1856's refusals or HEL-1861's log redaction.
- No new login error code or message (a failed start falls back to the legacy redirect kickoff); no change
  to the MCP connector OAuth flow (`mcp-connector-oauth`).
- Removing the legacy `GET /api/auth/google` (kept for cached bundles; removal is a later decision).
- No support for completing one sign-in in a different browser from the one that started it.

## Impact

- Backend: `OAuthRoutes`, `OAuthStateStore`/`OAuthStateRepository`, `AuthService` state delegation, `CookieConfig`
  (new binding-cookie builder), a new migration, auth route/repository specs.
- Frontend: `LoginPage`/`RegisterPage` Google button calls the start endpoint then navigates (pending state, no new
  copy; a failed start falls back to the legacy `GET /api/auth/google` navigation, covering an older backend); new
  `authService` call, a `navigateTo` helper, and `httpClient`'s 401 interceptor exempts the start call.
- Contract: `schemas/auth/google-oauth-start-response.schema.json` (new).
- Deploy: rolling-deploy overlap with old instances is handled by nullable columns (see design.md).
