# HEL-492: Google Sheets OAuth scope + token storage

## Description

Helio already has a Google OAuth stack for login: `OAuthRoutes.scala` (now at
`backend/src/main/scala/com/helio/api/routes/auth/`) does the redirect kickoff, code→token exchange
(`exchangeCodeForTokenImpl`), and userinfo fetch, with the login scope hardcoded to `"openid email profile"` in
`buildGoogleAuthUrl`. That flow discards the access token after fetching the profile and stores no refresh token
(login-only). Reading a user's Google Sheet needs an additional scope
(`https://www.googleapis.com/auth/spreadsheets.readonly`) plus a persisted, refreshable token per user so the Sheets
connector can read on refresh without re-consent.

This ticket adds the Sheets OAuth grant + token persistence. It is a prerequisite for the Sheets connector itself
(HEL-504). Parent epic: HEL-424.

## Scope

- Add an incremental-authorization flow for the Sheets read-only scope, distinct from login: a consent kickoff +
  callback that requests `spreadsheets.readonly` (with `access_type=offline` + `prompt=consent` to obtain a refresh
  token) reusing the token-exchange plumbing in `OAuthRoutes`. Keep login scope unchanged.
- Persist per-user Google OAuth tokens (access token + refresh token + expiry + granted scopes) via the centralized
  secret storage from HEL-460 (never inline plaintext in an unredacted response). Flyway migration for the token
  table: V165 (assigned by the driver; the ticket's "main at V59" is stale, main is at V162).
- Token refresh helper: exchange the refresh token for a new access token when expired, used by the Sheets
  connector's fetch/refresh.
- Read-only enforcement: request ONLY the `.readonly` Sheets scope.
- Redaction: tokens never appear in any API response (route through HEL-460 redaction).

## Acceptance criteria

- A logged-in user can grant the Sheets read-only scope and a refresh token is stored (redacted everywhere on the
  wire).
- The token-refresh helper returns a valid access token given a stored refresh token; expiry is respected.
- Only `spreadsheets.readonly` is requested (no write scope); login scope/flow is unchanged and still works.
- Backend tests with the Google token endpoint mocked (mirror `OAuthRoutes`' `exchangeCodeForTokenImpl` override hook
  pattern).
- Backward-compatible: existing sessions/login unaffected.

## Out of scope

- Reading sheet data / schema inference / the connector class (HEL-504), config UI and tiles (HEL-514, HEL-518).
- Key rotation (HEL-437).
- Google Cloud console changes (redirect URI, consent-screen scopes, sensitive-scope verification): owner deploy steps.

## Premise validation notes (orchestrator, 2026-12-18)

- HEL-460 (Done) shipped the redaction seam (`SecretField`/`HasSecrets`/`SecretRedaction`). Encryption at rest came
  from HEL-536: `EncryptedSecretBackend`, `MasterKeyProvider`, `connector_credentials` (V92, owner RLS) and
  `ConnectorCredentialRepository` (with `RewrapConnectorCredentialsJob` for rotation). This change builds on both.
- `exchangeCodeForTokenImpl(code, codeVerifier): Future[String]` returns only the access token; login now uses PKCE
  (HEL-1857) and a binding cookie.
- `ConnectorAuthType.OAuth2` is declared with `implemented = false` (HEL-2181).
