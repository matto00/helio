## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/google-sheets-oauth-grant/spec.md (all untracked in the
worktree; HEAD = b6cbf00bdaf5256a1fa9d919a26450d201fec7ef, identical to main's tip), against the live code at that HEAD.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` → `READY ambient=/home/matt/Development/helio branch=feature/google-sheets-oauth-tokens/hel-492`.
- **Migration number**: `git ls-tree origin/main .../db/migration/` tops out at V162 (V158, V160, V161, V162 the last
  four). V165 is free on origin/main now; task 1.1 re-checks before writing. OK.
- **Login untouched (claim D1)**: `OAuthRoutes.scala` (244 lines) builds `scope = "openid email profile"` in
  `buildGoogleAuthUrl` (line ~224). Its binding cookie Path is `/api/auth/google` (`OAuthBindingCookie.Path`), so it
  cannot interact with `/api/google-sheets/oauth/*`. The design edits no login file, and task 5.7 pins the login scope.
  OK.
- **D2, does the session cookie reach a top-level GET from accounts.google.com?** `CookieConfig`: prod `secure=true` gives
  `SameSite=None; Secure`. `SessionCookies.issue` uses Path `/` and is host-only on the API host. Prod API is
  `https://api.helioapp.dev` (docs/deployment.md:387, docs/helio-mcp-npm.md:23) and the app is `https://helioapp.dev`
  (`HELIO_APP_URL` in cd-backend.yml:105). Both are on the same registrable domain, so the cookie is not a third-party
  cookie, and a top-level GET navigation to the API sends it (it would be sent even under Lax). `requireCsrfHeader`
  (AuthDirectives.scala ~212) passes every `GET`, so the callback is not blocked. `cors(corsSettings)` wraps the tree,
  but a GET navigation carries no `Origin` header, so it is not rejected. Callback query values are masked in the error
  log by the existing `LogSafeUri` (HEL-1861). **D2 is viable.**
- **D3, state bound to the session user in place of the binding cookie**: a login-CSRF style attack (attacker's state and
  code replayed into a victim's browser) fails because `user_id = <session user>` matches no row. Phishing a victim
  through an attacker-started consent URL fails the same way. A signed-out victim gets `signed_out` and no state is
  consumed. Start is a `POST` behind `requireCsrfHeader` and CORS, so a cross-site page cannot mint a state for the
  victim. For this flow, binding to the session is at least as strong as the binding cookie. **Accepted.**
- **D4, read-only scope**: the scope is one constant and the start route takes no input, so there is no injection path.
  The callback allowlist fails closed when `scope` is missing. OK.
- **D5, can a client list or pick the new `connector_credentials` rows?** `git grep` finds no route caller of
  `ConnectorCredentialRepository.list/get`. `connectors.credential_id` is always the id the server just minted
  (`ConnectorRepository` create/complete/rotate; no caller-supplied id: ConnectorRepository.scala:55-57, 131-150,
  214-251). So no client can point a REST connector at a `google-sheets:*` credential and send the token to an arbitrary
  host. `rewrapAllBelow` re-wraps every row whatever its name, so the new rows are covered. The only other
  `connector_credentials` FK is V93 `ON DELETE RESTRICT` from `connectors`, which never references these rows. OK.
- **RLS**: V92 is owner-only, `USING` with no `WITH CHECK`, ENABLE + FORCE. The new tables add `WITH CHECK`, which is
  fine. The design proves both tables under a non-bypass role (`RlsTestRoleGrants`, task 5.5), which answers the
  MISTAKES.md "RLS never runs in dev/CI" trap. Both tables go through `withUserContext` on the app pool, with no
  privileged-pool access, so no V161-style `helio_privileged` grant is needed.
- **Redaction**: D8's "redaction by absence" is sound for the routes listed. Task 5.6 asserts against bodies, headers and
  captured logs.
- **Existing patterns**: no generic OAuth2 refresh client exists (`git grep refresh_token|grant_type` finds only
  `OAuthRoutes`), so `GoogleTokenClient` is not a duplicate. **One existing pattern IS overlooked; see CR1.**

### Verdict: REFUTE

### Change Requests

1. **D5/D7: concurrent token replacement orphans credential rows, including live refresh tokens.** Change D5/D7 and
   task 1.3/2.3, and add a test.
   - **The cause.** `connector_credentials` rows are immutable: the repository has `insertAction` and `deleteAction`,
     with no update. So "store the new access token" has to mean: insert a new row, repoint the
     `google_sheets_grants` column, and delete the old row.
   - **The orphan.** D7 calls concurrency "last write wins, both tokens are valid". Suppose two `accessTokenFor` calls
     for the same user both read `access_credential_id = X`. T1 inserts Y, repoints to Y and deletes X. T2 inserts Z,
     repoints to Z and deletes X again (0 rows). Y is now orphaned: no grant references it, and disconnect (which
     deletes the credentials the grant references) never removes it.
   - **Why it matters.** When Google rotates the refresh token, which D7 says it handles, the orphan is a **live refresh
     token** that survives `DELETE /api/google-sheets/oauth`. That contradicts the spec scenario "the grant and both
     credential rows are gone". It also defeats the purpose of disconnect.
   - **It will happen routinely.** A dashboard with several Sheets sources, or a scheduled run, refreshes concurrently
     at every expiry. A re-grant (D5 "replaces the row and deletes the old credential rows") races the same way against
     a refresh or a second callback.
   - **The pattern the code already has.** `ConnectorRepository`'s credential rotation (ConnectorRepository.scala:
     214-251, `.forUpdate`) serialises exactly this.
   - **Required.**
     - Make the Google HTTP call outside any transaction.
     - Then, in one `withUserContext` transaction, lock the grant row (`SELECT ... FOR UPDATE`), insert the new
       credential row(s), repoint the grant, and delete the credential ids **read under the lock**, never the ids from
       the pre-call read.
     - Do the same for re-grant (lock or upsert the `user_id` row first) and for disconnect and `invalid_grant`
       removal.
   - **Tests.** Add an acceptance signal: a test that runs two refreshes (and a refresh plus a re-grant) concurrently
     against the stub token endpoint. It asserts that afterwards the user's `connector_credentials` rows are exactly
     the ones the grant references. After disconnect it asserts zero `google-sheets:*` rows. Delete "last write wins,
     both tokens are valid" from D7.

2. **D1/D2/task 3.3: where the callback is mounted, and what a stale session cookie does, are unspecified.** Task 3.3
   says "Wire into the authenticated tree (callback optional-auth)". That can be read two ways.
   - **Reading 1.** Under `authDirectives.authenticate`, a signed-out user gets a JSON `401`, not the D2
     `302 ...googleSheets=signed_out`.
   - **Reading 2.** Under `authDirectives.optionalAuthenticate` (ApiRoutesTree.scala ~157), a no-cookie request gets
     `None` and can redirect `signed_out`. But a present-but-unresolvable session cookie gets a raw JSON `401` on the
     API origin (AuthDirectives `optionalAuthenticate`: `Success(None) => complete(401)`), again not the D2 redirect.
   - **Required.** State the exact mount point (the `optionalAuthenticate` branch or an equivalent pre-`authenticate`
     slot). State the behaviour for an invalid or expired cookie: either it redirects `signed_out`, or it is
     documented as an accepted JSON `401`. A PAT bearer is impossible on a navigation, but say what happens if one is
     present. Add the stale-cookie case to task 5.2 and to the spec's callback scenarios. Do not reuse
     `completionIdentity`: its scaladoc restricts it to the completion routes.

### Non-blocking notes

- `RlsPolicyGuardSpec.rlsTables` (and its catalog-completeness check) must list both new tables in this PR, or it
  fails. Add this to task 1.1 or 5.5 so the executor does not find it by a red CI run.
- `google_sheets_grant_states`: expired rows are pruned only when the same user starts again, so abandoned states from
  users who never return stay for good. Login's `oauth_states` has the same shape. It is acceptable, but consider
  pruning on consume as well, or note the residue.
- A PAT holder (an agent through MCP) can call `POST .../start` and receive a consent URL for the PAT's user. The
  callback still needs that user's browser session, so this is not an escalation. Decide deliberately whether start
  should refuse PAT callers, as `emailVerificationRoutes.sendRoute` does ("a PAT is refused inside").
- The authorization `code` will appear in Cloud Run's request log (a platform log, outside the app). PKCE makes it
  useless without the verifier. Worth one line in the PR's security notes.
- No frontend entry point exists in this ticket, so "a logged-in user can grant" is exercised through the API only (UI is
  HEL-514/518). Say so in the PR so the AC is not over-claimed.
