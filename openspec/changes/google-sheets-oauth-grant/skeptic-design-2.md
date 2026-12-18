## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: ticket.md, proposal.md, design.md (D1-D10, incl. D2a and D5a), tasks.md and
specs/google-sheets-oauth-grant/spec.md, all untracked in the worktree. I checked them against the live code at
HEAD = origin/main = b6cbf00bdaf5256a1fa9d919a26450d201fec7ef. I read the round-1 report as a set of claims and
re-derived each point myself.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/google-sheets-oauth-tokens/hel-492`.
- **Migration**: after `git fetch origin main`, `git ls-tree origin/main .../db/migration/` tops out at V160, V161 and
  V162. V165 is free. Task 1.1 re-checks it before writing.
- **Round-1 CR1 (orphaned credentials) is fixed in the design.**
  - `ConnectorCredentialRepository` has only `insertAction` and `deleteAction`, with no update, so a replacement
    has to insert, repoint and then delete.
  - D5a copies `ConnectorRepository.rotateCredential` (ConnectorRepository.scala ~208-251). That code takes
    `.forUpdate` first, then inserts the new row, repoints, and deletes the old row, all in one `withUserContext`
    transaction.
  - D5a also:
    - keeps every Google call outside the transaction;
    - deletes only the ids it read under the lock;
    - relies on the `user_id` primary key to settle a race between two first grants, where the loser's whole
      transaction rolls back;
    - makes a refresh that lost the race against a re-grant or disconnect write nothing.
  - Under PostgreSQL row locking, every serial interleaving of refresh, refresh, re-grant and disconnect leaves only
    the credential rows the grant row references. I traced each one.
  - The "last write wins" wording is gone from D7. Spec scenario "Concurrent token replacement leaves no orphan" and
    task 5.8 give the acceptance signal.
- **Round-1 CR2 (mount point and stale cookie) is fixed in the design.**
  - I read AuthDirectives.scala (232 lines). `authenticate` and `optionalAuthenticate` both answer a JSON `401` to a
    cookie that is present but does not resolve. `completionIdentity`'s scaladoc restricts it to the completion
    routes. The design's premises are true.
  - D2a names a new `sessionRedirectIdentity`. It is cookie-only and maps each case to a fixed redirect:
    - a stale cookie or no cookie redirects to `signed_out`;
    - a lookup failure redirects to `unavailable`.
  - The callback mounts in the public `concat` branch, beside `pathPrefix("auth")` and ahead of `optionalAuthenticate`
    (ApiRoutesTree.scala:149-166).
  - Start, status and disconnect mount under `authenticate`. Start refuses a PAT caller with `403`, the same pattern
    as `EmailVerificationRoutes.sendRoute` (`SESSION_REQUIRED` 403).
  - Spec scenarios and tasks 3.3, 3.4 and 5.9 cover this.
- **State/CSRF on the callback**:
  - `requireCsrfHeader` passes every `GET`, so the callback is not blocked.
  - Start is a `POST` behind `requireCsrfHeader` and CORS, so a cross-site page cannot mint a state for the victim.
  - The consume is `DELETE ... WHERE state AND user_id = session user AND expires_at > now() RETURNING`, under owner
    RLS and before any Google call. It is single-use and bound to the user.
  - With PKCE S256 on top, the attacks below fail:
    - injecting an attacker's code or state into a victim's browser;
    - replaying a state;
    - phishing with a consent URL the attacker started.
  - `OAuthStateStore.TtlSeconds` (300) and `s256Challenge` exist (OAuthStateStore.scala:39, 42).
  - The Location header is built only from `HELIO_APP_URL` plus a fixed code, so it cannot be an open redirect.
  - `Referrer-Policy: no-referrer` stops the code leaking to the app through a Referer header.
- **Readonly scope only**:
  - The consent URL's scope is one constant, with no `include_granted_scopes` (D4).
  - The callback allowlist fails closed when the scope is missing or extra.
  - Login's scope is the literal `"openid email profile"` (OAuthRoutes.scala:227), and task 5.7 pins it.
- **Login unchanged**:
  - D1 edits no login file (`OAuthRoutes`, `OAuthStateRepository`, `oauth_states`, `AuthService`).
  - Login gets its Google settings from `requireEnv` in app/Main.scala:132-134. The new `GOOGLE_SHEETS_REDIRECT_URI`
    is optional (D9), so boot is unaffected.
- **Tokens at rest**:
  - Tokens are stored as `connector_credentials` rows (V92: envelope-encrypted, owner RLS, ENABLE + FORCE).
  - `insertAction` encrypts before it touches the database. A `Left` writes nothing, which is where D5's
    `storage_unavailable` comes from.
  - `rewrapAllBelow` filters only on `key_id`, so rotation covers the new rows.
  - `git grep` finds that the only FK into `connector_credentials` is `connectors.credential_id`, and that id is
    always server-minted. No client path can aim a REST connector at a `google-sheets:*` row.
- **Redaction in responses and logs**:
  - D8 keeps tokens out of every response type, and every type that holds a token overrides `toString`.
  - The top-level handler logs request URIs through `LogSafeUri.render`, which masks every query value, `code` and
    `state` included (LogSafeUri.scala; TopLevelErrorHandlers.scala:48).
  - Task 5.6 asserts that no token appears in bodies, headers or captured log lines.
- **RLS (it never runs in dev/CI)**:
  - Both tables get owner `USING` + `WITH CHECK` and ENABLE + FORCE.
  - Task 5.5 runs `RlsTestRoleGrants` under a non-bypass role.
  - Task 1.4 adds both tables to `RlsPolicyGuardSpec.rlsTables`. That spec's catalog-completeness check would
    otherwise go red.
  - The migration has no data DML, so the trap where Flyway runs as the non-BYPASSRLS `helio` role does not apply.
- **AC trace**:
  - grant plus stored refresh token: D3, D4, D5 and tasks 5.2/5.6.
  - refresh helper honours expiry: D7 and task 5.4.
  - readonly only, login unchanged: D4, D1 and task 5.7.
  - mocked token endpoint through override hooks: D6 and task 5.3.
  - backward-compatible: D1 and D9.
  - Every AC maps to at least one task.
- **Placeholders/contradictions**: I found no TODO or TBD. The proposal, design, spec and tasks agree with each other.
  The README already names HEL-492 as one filler of `oauth2` (connectors README:43), and D7 keeps
  `implemented = false`. These are consistent.

### Verdict: CONFIRM

### Non-blocking notes (the executor should act on the first two; neither needs another design round)

1. **`docs/user-reference-inventory.md` and `V119OwnerFkMigrationSpec` are not in the plan.** The spec
   (V119OwnerFkMigrationSpec.scala:150-162) compares every FK to `users(id)` in a fully migrated DB against the
   `| Table | Column | ON DELETE |` table in that doc. V165 adds two such FKs, so the spec goes red unless both rows are
   added in this PR. Add it to task 1.1 or 4.x.
2. **`google_sheets_grant_states.user_id` has no stated FK action.** D3 lists the column only. Use
   `REFERENCES users(id) ON DELETE CASCADE`, like `oauth`-adjacent tables such as `email_link_tokens`. `NO ACTION`
   would block `DELETE FROM users` while a pending state exists.
3. **The FK ordering on `refresh_credential_id` is a silent hazard.** It is `ON DELETE CASCADE`, unlike
   `connectors.credential_id` (RESTRICT, which fails loudly). If a replacement deletes the old refresh row before it
   repoints, the grant row is silently cascaded away. D5a states insert → repoint → delete. Keep that order, and have
   the task 5.8 concurrency spec assert that the grant row still exists after a refresh-token rotation.
4. **Scope the identity directive tightly.** `sessionRedirectIdentity` must sit inside an exact
   `get & path("google-sheets" / "oauth" / "callback")` match, or a non-consuming `pathPrefixTest` in the style of the
   completion mount. Wrapped around a wider `pathPrefix("google-sheets" / "oauth")`, it would answer `302 signed_out`
   to PAT or stale-cookie calls of start, status and disconnect before they reach `authenticate`. Tasks 5.1 and 5.9
   would catch the start case. Status called by a PAT is not tested; consider one assertion.
5. **A Google response that fails to parse must not log the body.** spray-json's `ParsingException` message quotes
   an excerpt of the input. If `GoogleTokenClient` copies OAuthRoutes' `body.parseJson` inside the Future, a
   malformed 200 response can put token text into `log.error`. Map parse failures to a fixed error (D6 already says
   "never the response body"). One stub case in task 5.6 with a malformed body would prove it.
6. **The callback with `HELIO_APP_URL` unset is unspecified.** Start answers `503` in that case, but a stray
   callback has no origin to redirect to. A plain `503` is fine; just make it deterministic.
7. The consent screen may be completed with a Google account other than the one used for login (there is no
   `login_hint`). This is acceptable for a user's own read grant. Worth one line in the PR's notes for HEL-504/514.
