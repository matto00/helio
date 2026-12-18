## Why

The Google Sheets connector (HEL-504) needs to read a user's sheets on every refresh without asking them to consent
again. Helio's Google OAuth today is login-only: it requests `openid email profile`, throws the access token away
after reading the profile, and stores no refresh token. There is no per-user, refreshable Google token anywhere.

## What Changes

- A separate, authenticated Google grant flow for Sheets: a start route that answers Google's consent URL requesting
  only `https://www.googleapis.com/auth/spreadsheets.readonly` (`access_type=offline`, `prompt=consent`, PKCE S256),
  and a callback that validates a user-bound, single-use state, exchanges the code, checks the granted scope and
  stores the tokens. Login (`/api/auth/google*`) is not touched.
- Per-user token storage: the refresh and access tokens are envelope-encrypted rows in `connector_credentials`
  (HEL-536), referenced from a new owner-RLS `google_sheets_grants` table that holds expiry and granted scopes.
  Grant states live in a new owner-RLS `google_sheets_grant_states` table. Migration V165.
- A token provider (`accessTokenFor(userId)`) that returns a stored access token while it is valid and otherwise
  refreshes it at Google's token endpoint and stores the new one. A revoked grant is removed and reported as
  "reauthorization required". This is what the `oauth2` auth type (HEL-2181) plugs into for Sheets.
- A status route (connected, scopes, timestamps; never a token) and a disconnect route.
- Feature is off until configured: a new `GOOGLE_SHEETS_REDIRECT_URI`; the Google client id and secret are reused.
- Docs: env-vars skill, api-contract skill, connectors README (Sheets worked example corrected).

## Capabilities

### New Capabilities
- `google-sheets-oauth-grant`: a user's read-only Google Sheets grant: consent, token storage, refresh, status,
  disconnect and redaction.

### Modified Capabilities

## Non-goals

- Reading sheet data, schema inference, the connector class, the brand tile or any UI (HEL-504, HEL-514, HEL-518).
- Key rotation for the new rows beyond what `RewrapConnectorCredentialsJob` already does (HEL-437).
- Revoking the token at Google on disconnect.
- Google Cloud console changes (redirect URI, consent-screen scope, sensitive-scope verification): owner deploy steps.
- Any change to login, its scopes, its state table or its callback.

## Impact

Backend only: new routes under `/api/google-sheets/oauth`, two tables (V165), a token client and provider, wiring.
No frontend change, no change to existing responses.
