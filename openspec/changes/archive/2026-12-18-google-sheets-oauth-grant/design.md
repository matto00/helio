## Context

- Login: `api/routes/auth/OAuthRoutes.scala`. Scope `"openid email profile"`, PKCE S256 and a binding cookie (HEL-1857),
  state in `oauth_states` (V105/V153, deny-all RLS, privileged pool only, unauthenticated requests).
  `exchangeCodeForTokenImpl(code, codeVerifier): Future[String]` returns only the access token; `tokenEndpoint` is a
  hook so a spec can point the real exchange at a local server.
- Secrets: HEL-460 is the redaction seam (`SecretField`/`HasSecrets`/`SecretRedaction`, `"***"`). Encryption at rest is
  HEL-536: `EncryptedSecretBackend` + `EnvMasterKeyProvider`, rows in `connector_credentials` (V92, owner RLS + FORCE),
  `ConnectorCredentialRepository.insertAction/decryptForUse/delete`, and `RewrapConnectorCredentialsJob` for rotation.
  No route lists `connector_credentials` rows (checked: `list` has no route caller).
- `ConnectorAuthType.OAuth2` is vocabulary only (HEL-2181, `implemented = false`).
- Prod: the SPA and API are different origins; `helio_session` is `SameSite=None; Secure` in prod, `Lax` in dev. Both
  are sent on a top-level GET navigation to the API origin. `HELIO_APP_URL` (`AppOrigin`) is set by CD.
- Highest migration on main: V162. This change uses V165 (driver-assigned; V164 belongs to another lane).

## Goals / Non-Goals

**Goals:** consent for `spreadsheets.readonly` only; refresh token stored encrypted per user; a refresh helper that
respects expiry; no token on the wire or in a log; login byte-for-byte unchanged.

**Non-Goals:** sheet reads, the connector class, UI, token revocation at Google, console changes, key rotation work.

## Decisions

**D1. Separate routes, login untouched.** New `GoogleSheetsOAuthRoutes` in the authenticated tree:
`POST /api/google-sheets/oauth/start` → `200 {authorizationUrl}`; `GET /api/google-sheets/oauth/callback`;
`GET /api/google-sheets/oauth` → status; `DELETE /api/google-sheets/oauth` → `204`. No edit to `OAuthRoutes`,
`OAuthStateRepository`, `oauth_states` or `AuthService`. Alternative rejected: a `purpose` column on `oauth_states` plus
a dispatching login callback, which changes login's consume predicate and its RLS model (deny-all, no user).

**D2. The redirect URI is the API callback, not an SPA page.** Google redirects the browser to
`GOOGLE_SHEETS_REDIRECT_URI` (the API's `/api/google-sheets/oauth/callback`). The callback finishes server-side and
answers `302` to `HELIO_APP_URL` + `/?googleSheets=connected` or `?googleSheets=<error_code>`, with
`Cache-Control: no-store` and `Referrer-Policy: no-referrer`. The code never lands in an SPA URL and no frontend page
is needed in this ticket. Error codes: `signed_out`, `invalid_state`, `access_denied`, `scope_not_granted`,
`no_refresh_token`, `exchange_failed`, `storage_unavailable`, `unavailable`. The Location never carries Google's raw
`error` text.

**D2a. Mount points and identity (design round 1).** Start, status and disconnect mount in the authenticated tree
(`ApiRoutesTree`, under `authenticate`). Start is session-only: a PAT caller gets `403` (consent needs a browser, and an
agent must not be able to mint a consent URL for a user, like the email-verification send route). Status and
disconnect accept any authenticated caller. The callback mounts in the public part of the tree, beside
`pathPrefix("auth")`, never under `authenticate` or `optionalAuthenticate` (both answer a JSON `401` to a present but
stale cookie). It resolves identity through a new, dedicated `AuthDirectives.sessionRedirectIdentity`: the session
cookie only (an `Authorization` header is ignored); a valid session → `Some(user)`; no cookie or a cookie that does
not resolve (unknown, expired, revoked) → `None` → `302 ...=signed_out`, no state consumed, Google not called; a failed
lookup (DB error) → `302 ...=unavailable`. `completionIdentity` is not reused (its docs restrict it to completion).
Alternative rejected: reuse `/auth/callback` (the login SPA page), which cannot tell the two flows apart.

**D3. User-bound, single-use state with PKCE.** New table `google_sheets_grant_states(state PK, user_id, code_verifier,
expires_at)`, owner RLS, accessed through `DbContext.withUserContext` (the user is known at start, unlike login). Start
issues a 128-bit state and a 256-bit verifier (same shapes as `OAuthStateRepository`), TTL `OAuthStateStore.TtlSeconds`,
and prunes that user's expired rows. The callback consumes atomically:
`DELETE ... WHERE state = ? AND user_id = <session user> AND expires_at > now() RETURNING code_verifier`, before any
call to Google. The session is the binding, so no binding cookie: a callback for a state started by another user (or
an attacker's own state replayed into a victim's browser) matches no row and is refused. PKCE challenge via
`OAuthStateStore.s256Challenge`.

**D4. Only the read-only scope, enforced twice.** One constant `SheetsReadonlyScope =
"https://www.googleapis.com/auth/spreadsheets.readonly"`; the consent URL's `scope` is exactly that, with
`access_type=offline`, `prompt=consent`, no `include_granted_scopes` (least privilege: the token holds Sheets read
only). The callback splits the returned `scope` and requires it to contain `SheetsReadonlyScope` and nothing outside
`{SheetsReadonlyScope, openid, email, profile, userinfo.email, userinfo.profile}` (Google may echo earlier grants);
otherwise `scope_not_granted` and nothing is stored. A response with no `refresh_token` → `no_refresh_token`.

**D5. Storage reuses `connector_credentials`.** Refresh and access tokens are each one `connector_credentials` row
(`insertAction`, names `google-sheets:refresh` / `google-sheets:access`), so they are envelope-encrypted and covered by
`RewrapConnectorCredentialsJob` with no new crypto. New table `google_sheets_grants(user_id PK → users ON DELETE
CASCADE, refresh_credential_id NOT NULL → connector_credentials ON DELETE CASCADE, access_credential_id NULL →
connector_credentials ON DELETE SET NULL, access_expires_at, scopes TEXT NOT NULL, created_at, updated_at)`. Owner
policy `USING` and `WITH CHECK` on `user_id = current_setting('app.current_user_id')::uuid`, ENABLE + FORCE RLS, like
V92. Encryption failure (no master key) stores nothing and answers `storage_unavailable`.

**D5a. Every grant mutation is serialised on the grant row (design round 1).** `connector_credentials` rows are
insert/delete only, so replacing a token means insert, repoint, delete the old row. Mirroring
`ConnectorRepository.rotateCredential` (`.forUpdate` first): each mutation (callback store, refresh store, disconnect,
`invalid_grant` removal) is ONE `withUserContext` transaction whose first statement locks the user's grant row
(`SELECT ... FOR UPDATE`), and it deletes exactly the credential ids read under that lock. All Google calls happen
before the transaction, never inside it. First grant with no row: the grant insert is guarded by the `user_id`
primary key; a concurrent first grant fails on the key and its whole transaction (credential inserts included) rolls
back, so the loser leaves no rows (the callback then re-reads and, if a grant now exists, still answers `connected`).
Refresh store: if the locked row is gone or its `refresh_credential_id` differs from the one the refresh started from
(a re-grant or disconnect won), nothing is written and the fresh access token is returned unpersisted. Invariant,
tested under concurrency: the only `google-sheets:*` credential rows a user has are the ones their grant row references,
and none after disconnect.

**D6. `GoogleTokenClient`, hooks like `OAuthRoutes`.** Holds client id/secret/redirect URI and a `tokenEndpoint` hook.
Protected `exchangeCodeImpl(code, codeVerifier): Future[GoogleTokenGrant]` and
`refreshImpl(refreshToken): Future[GoogleTokenGrant]` (the AC's override-hook pattern); the default bodies POST the form
to `tokenEndpoint`. `GoogleTokenGrant(accessToken, refreshToken: Option, expiresIn, scope)` has a redacted `toString`.
Failures carry a status and Google's `error` code only (`invalid_grant` → revoked); never the response body.

**D7. `GoogleSheetsTokenProvider.accessTokenFor(userId)`** →
`Future[Either[GoogleSheetsTokenError, String]]` with `NotConnected | ReauthorizationRequired | Unavailable`. Returns the
stored access token when `access_expires_at > now + 60 s` (injected `Clock`); otherwise refreshes, stores the new access
token (and a rotated refresh token when Google returns one), and returns it. `invalid_grant` deletes the grant and
returns `ReauthorizationRequired`. Concurrent refreshes serialise on the grant row (D5a): the later store replaces
the earlier access token and deletes its row; both tokens stay valid at Google. This is the seam the
`oauth2` auth type plugs into for Sheets (HEL-504); `ConnectorAuthType.OAuth2` stays `implemented = false` because no
create path uses it yet.

**D8. Redaction by absence.** No response type has a token field: start answers only the URL, status answers
`{connected, scopes, grantedAt, updatedAt}`, the callback answers a redirect. `HasSecrets` is not used because no
config payload carries a token; tokens live only in `connector_credentials`. Every token-holding type overrides
`toString`. Tests assert stub token values never appear in any response body, header or captured log line.

**D9. Off until configured.** `GOOGLE_SHEETS_REDIRECT_URI` is optional (not `requireEnv`): the backend boots without
it. Start answers `503 {code: GOOGLE_SHEETS_UNAVAILABLE}` when it, `HELIO_APP_URL` or the Google client id/secret is
missing. CD is not changed. Owner deploy steps (PR body): add the redirect URI to the OAuth client, add the scope to
the consent screen, Google sensitive-scope verification, then set the variable in `cd-backend.yml`.

**D10. Docs.** `helio-env-vars` (new variable), `helio-api-contract` (four routes, own section), connectors README
(Sheets worked example: auth comes from this grant, not HEL-595, which is generic REST OAuth2).

## Risks / Trade-offs

- `connector_credentials` gains rows no user named; harmless while nothing lists them. A future list route must
  filter the `google-sheets:` names (noted in the README).
- The callback is a full-page API response; a signed-out user lands back on the app with `signed_out`.
- `prompt=consent` asks every time the user connects; accepted, it guarantees a refresh token.
- RLS never runs in dev/CI (superuser): both policies are proven with `RlsTestRoleGrants` under a non-bypass role,
  and both tables are added to `RlsPolicyGuardSpec.rlsTables`.
- Expired grant states are pruned only for the user who starts again (RLS scopes the prune). An abandoned state is
  inert (expired, user-bound); a global sweep is not added.
- Google's authorization code appears in the API's request log URL; PKCE makes it useless without the stored verifier.
- No UI in this ticket: "a user can grant" is exercised through the API and route specs only; the PR says so.

## Planner Notes

- Self-approved: route prefix `/api/google-sheets/oauth`; credential names; error codes; 60 s expiry skew; no Google
  revoke on disconnect (non-goal, disconnect deletes local rows).
- Files near 400 lines (`ApiRoutesTree.scala`, `ApiRoutesServiceWiring.scala`, `Main.scala`): check before growing;
  a file this change grows past ~400 is split in this change.
