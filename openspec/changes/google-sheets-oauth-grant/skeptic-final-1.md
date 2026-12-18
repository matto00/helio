## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `68d7c4f8ba216997bc1092d800438b7968758aa7`. The base was resolved live with `resolve-review-base.sh`:
`b6cbf00bdaf5256a1fa9d919a26450d201fec7ef` (origin/main). The spawn-cwd guard printed `READY`. There are no `frontend/**`
changes, so the UI step (step 4) does not apply and I started no servers.

### What I verified (with evidence)

**Acceptance criteria, traced to code**

1. *A user can grant the read-only scope, and the refresh token is stored and redacted.*
   - `GoogleSheetsGrantService.start` / `complete`, and `GoogleSheetsGrantRepository.storeGrant`.
   - Tokens are written only via `ConnectorCredentialRepository.insertAction`, so they are envelope-encrypted.
   - `GoogleSheetsOAuthCallbackSpec` "store both tokens encrypted" asserts the ciphertext holds neither token: it runs a `position(...)` SQL probe.
   - No response type has a token field. Status returns `GoogleSheetsGrantStatusResponse` and has a schema; start returns only the URL; the callback returns a 302 with a fixed code.
2. *The refresh helper returns a valid token and respects expiry.*
   - `GoogleSheetsTokenProvider.accessTokenFor` uses a 60 s skew on an injected `Clock`.
   - `invalid_grant` leads to `removeIfRefreshCredential` and `ReauthorizationRequired`.
   - `GoogleSheetsTokenProviderSpec` has 7 cases covering this, including the skew boundary.
3. *Only `spreadsheets.readonly` is requested; login is unchanged.*
   - The consent URL's `scope` is the single constant `GoogleSheetsScopes.Readonly`.
   - The callback also refuses a returned scope outside the allowed set (`acceptable`).
   - The branch diff does not touch `OAuthRoutes`, `OAuthStateRepository`, `oauth_states` or `AuthService`. In `AuthDirectives` it only adds code (a new directive and an ADT).
   - `GoogleSheetsOAuthStartSpec` "Google sign-in (login) still requests exactly openid email profile" passes.
   - All 7 `GoogleOAuth*` login specs pass in my run.
4. *Backend tests mock the token endpoint (the override-hook pattern).*
   - `GoogleTokenClient` has `protected exchangeCodeImpl` / `refreshImpl` and a `tokenEndpoint` hook.
   - `GoogleTokenClientSpec` drives the real HTTP code against a local server.
5. *Backward compatible.*
   - `GOOGLE_SHEETS_REDIRECT_URI` is optional (`sys.env.get`, not `requireEnv`). While it is unset, start and the callback answer 503.
   - The callback is mounted on its exact path only. The identity spec has a case showing that a stale cookie elsewhere is still 401.

**Security probes the driver asked for**

- **Tokens at rest:** stored only in `connector_credentials`, with insert/delete semantics. `RewrapConnectorCredentialsJob` updates rows in place (`rewrapAllBelow` does `.update`), so grant pointers survive a key rotation.
- **Redaction:**
  - Every new `log.warn` prints a class name, or a status plus a `[a-z_]{1,64}` error code. `GoogleTokenException` never stores the body, and `unparseable` has no cause.
  - `GoogleTokenGrant` and `IssuedGrantState` override `toString`.
  - The redirect `Location` never echoes Google's `error` text.
  - **My own mutation:** I changed the refresh-failure log in `GoogleSheetsTokenProvider` to `e.getMessage`. `GoogleSheetsRedactionSpec` fails with `"Google Sheets token refresh failed (Google said: stub-access-token-1)" included substring "stub-access-token-1"`, so the redaction test does catch this.
  - Patch: `/home/matt/Development/helio/.concertino/runs/HEL-492/evidence/.concertino/scratch/HEL-492/skeptic-mut-log-message.patch`
  - Output: `/home/matt/Development/helio/.concertino/runs/HEL-492/evidence/.concertino/scratch/HEL-492/skeptic-mut-log-message.txt`
  - I ran it in a `git worktree add --detach` scratch worktree, applied the patch with `git apply`, and removed the worktree afterwards. The lane worktree is untouched.
- **State/CSRF on the callback:**
  - The state is consumed with `DELETE ... WHERE state = ? AND user_id = ? AND expires_at > now() RETURNING code_verifier` under `withUserContext`. This runs before any Google call, including on the `access_denied` path.
  - A state from an attacker's own account, replayed into a victim's browser, matches no row, so login-CSRF-style account linking is refused (callback spec "another user's state").
  - PKCE S256 comes from `OAuthStateStore.s256Challenge`.
  - Start is a POST under `requireCsrfHeader` and refuses PATs (403).
- **`sessionRedirectIdentity`:**
  - It reads the cookie only and uses the same `findValidSession` call as `authenticate`'s cookie branch, so there is no weaker identity check.
  - A lookup failure gives `LookupFailed`, which redirects with `unavailable`.
  - It is mounted only through `callback(...)` on `path("google-sheets"/"oauth"/"callback")`, inside `requireCsrfHeader`, the rate limiter and `confineScopedToken`, like the other public branches.
- **RLS:**
  - V165 has ENABLE + FORCE on both tables and owner policies with USING and WITH CHECK.
  - `GoogleSheetsRlsSpec` runs under the non-bypass `helio_app_test` role (`RlsTestRoleGrants.grantAndProve`) and asserts `42501` on a forged insert.
  - `GoogleSheetsStatePredicateSpec` runs on a superuser `DbContext` and first proves the premise (`rolsuper = true`, and the other user's row is visible). That makes the SQL `user_id` predicates the only thing under test. The evaluator's mutation logs show each predicate removal going red.
  - Both tables were added to `RlsPolicyGuardSpec.rlsTables`.
- **Serialisation with FOR UPDATE:**
  - Every grant mutation (`storeGrant`, `storeRefreshed`, `removeWhere`) is one `withUserContext` transaction. `DbContext.withUserContext` = `.transactionally`.
  - Each transaction locks the user's grant row first, inserts, repoints, then deletes the old ids read under the lock.
  - A first-grant race rolls back whole on the PK (`23505` → `LostRace`, and the callback re-reads).
  - Encryption happens before the transaction, so a missing master key writes nothing.
  - `GoogleSheetsGrantConcurrencySpec` (6 cases, including an 8-iteration unsynchronised race) asserts there are no orphaned `google-sheets:*` credentials.
- **`tokenEndpoint` seam:** `git grep tokenEndpoint -- backend/src/main` shows it is read only in `GoogleSheetsWiring`. `Main.scala` builds `GoogleSheetsSettings(redirectUri = sys.env.get("GOOGLE_SHEETS_REDIRECT_URI"))` and nothing else, so no env var or config can redirect token traffic in production.

**Docs**

- The env-vars skill row, the api-contract section and the connectors README match the code:
  - the TTL "5 minutes" matches `OAuthStateStore.TtlSeconds = 300`;
  - only start and the callback answer 503;
  - the error codes match `GoogleSheetsGrantService`.
- `user-reference-inventory.md` has both FK rows and the credential FK row.
- `pr-body-draft.md` owner steps are accurate:
  - `cd-backend.yml` uses `--update-env-vars` and `infra/deploy-backend.sh` uses `--set-env-vars`, so both must get the variable, as the PR says;
  - `CONNECTOR_MASTER_KEY` is already set as a secret in both deploy paths, so storage works once the variable is set.

**Gates (my own run, on HEAD)**

- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.googlesheets.* com.helio.infrastructure.persistence.RlsPolicyGuardSpec *V119OwnerFkMigrationSpec com.helio.api.routes.auth.*"`: exit 0.
  - Summary: `Total number of tests run: 452`, `Suites: completed 41, aborted 0`, `Tests: succeeded 452, failed 0`.
  - All 10 `GoogleSheets*`/`GoogleTokenClient` suites are listed in the log.
  - Log: `/home/matt/Development/helio/.concertino/runs/HEL-492/evidence/.concertino/scratch/HEL-492/skeptic-final-1-sbt.txt`
- For the hook, the full 8-shard suite and the frontend jest run, I rely on the evaluator's persisted raw logs (`eval2/`). The non-backend part of the diff is docs and one schema only.

### Verdict: CONFIRM

### Non-blocking notes

- `evaluation-2.md` is untracked in the worktree (`git status`: `?? .../evaluation-2.md`). The orchestrator should commit it before delivery.
- `mutations/mut-untrimmed-token-client.patch` still has a placeholder hunk header and does not apply (the evaluator flagged this too). Regenerate it with `git diff` if the evidence should reproduce.
- `GoogleSheetsWiring` builds its own `EncryptedSecretBackend(new EnvMasterKeyProvider())` when no spec backend is given, separate from Main's. It is functionally equivalent. HEL-504 could share the one instance.
- Status and disconnect accept a PAT, so an agent can disconnect a user's Sheets grant. This was approved at the design gate (D2a). Revisit it if a read-only PAT scope ever exists.
- The authorization code still reaches the API request log in the callback URL. The design accepts this because PKCE makes the code useless without the stored verifier.
