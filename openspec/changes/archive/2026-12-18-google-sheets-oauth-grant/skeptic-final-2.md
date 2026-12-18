## Skeptic Report — final gate (round 1, skeptic-final-2.md)

Reviewed HEAD `5595018632eb1b3c5367629a5d508bb98adf1766` (merge of origin/main `35fc6d1fc` into `0917ccf4c`). The
base was resolved live with `resolve-review-base.sh`: `35fc6d1fcc4304abfdb332989119e5923585c90f`, equal to
`origin/main` after a fresh `git fetch`. The spawn-cwd guard printed `READY`. The branch diff has no `frontend/**` or
`e2e/**` file, so step 4 (UI judgment) does not apply and I started no servers.

### What I verified (with evidence)

**The whole branch diff against the live base (56 files)**

I read the full diff of every `backend/src/main`, `.claude`, `docs` and `schemas` file myself, rather than relying on
skeptic-final-1 or evaluation-3. The code matches the spec in `openspec/specs/google-sheets-oauth-grant/spec.md`.

**Acceptance criteria, traced to code on this head**

1. *Grant the read-only scope; a refresh token is stored; redacted on the wire.*
   - Flow: `GoogleSheetsGrantService.start` → consent URL; `complete` → `GoogleSheetsGrantRepository.storeGrant`.
   - Storage: tokens are written only through `ConnectorCredentialRepository.insertAction` (envelope-encrypted rows
     `google-sheets:refresh` / `google-sheets:access`). `google_sheets_grants` holds pointers only.
   - Wire: the status route returns `GoogleSheetsGrantStatusResponse(connected, scopes, grantedAt, updatedAt)` only. Start
     returns the URL only. The callback returns a 302 with a fixed status code.
   - Other: `GoogleTokenGrant.toString` and `IssuedGrantState.toString` are redacted. Every `log.warn` prints a class
     name, or a status plus a `[a-z_]` error code.
2. *The refresh helper returns a valid token and respects expiry.*
   - `GoogleSheetsTokenProvider.accessTokenFor` refreshes when the token expires within `SkewSeconds = 60` on an
     injected `Clock`.
   - `invalid_grant` → `removeIfRefreshCredential` → `ReauthorizationRequired`.
3. *Only `spreadsheets.readonly` is requested; login is unchanged.*
   - The `scope` parameter is the single constant `GoogleSheetsScopes.Readonly`. `acceptable` refuses any returned
     scope outside the allowed set.
   - The diff touches no `OAuthRoutes`/`OAuthStateRepository`/`AuthService`. `AuthDirectives` only gains a new
     directive and ADT.
4. *Tests mock the Google token endpoint (override-hook pattern).*
   - `GoogleTokenClient` has `protected exchangeCodeImpl`/`refreshImpl` and a `tokenEndpoint` hook.
   - The only production construction is `Main` → `GoogleSheetsSettings(redirectUri = sys.env.get(...))`, so the
     endpoint seam cannot be set from config in prod.
5. *Backward-compatible.*
   - `GOOGLE_SHEETS_REDIRECT_URI` is optional. `ApiRoutes` defaults to `GoogleSheetsSettings()` (flow off), and start
     and the callback then answer 503.
   - The callback is mounted on its exact path only.

**Merge interaction with HEL-1717 (the specific concern)**

- HEL-1717 (`b6cbf00bd..35fc6d1fc`) changed these backend main files: `ConnectorAuthShape`, `ConnectorHeaders` (new),
  `RestRequestComposer`, `ConnectorEntityService` and the connectors `README.md`. None of them is in our diff except the
  README. It added no migration and did not touch `ConnectorCredentialRepository` or `connector_credentials`.
- Something that lists or sweeps credentials could see or delete our token rows. I found none.
  - `git grep connector_credentials -- backend/src/main` and the repository's call sites show `list(userId)` has no
    production caller.
  - `ConnectorRepository` deletes only credential ids it holds itself.
  - `RewrapConnectorCredentialsJob` updates rows in place, so the grant's pointers survive a re-wrap.
- `git diff 35fc6d1fc...HEAD` shows the documentation merge was additive:
  - `SKILL.md` is a pure +5, and HEL-1717's "Connector request headers" bullet is intact after our section.
  - The README changes only the "Where auth lives" sentence and the worked-example heading and step 4. HEL-1717's
    sections are untouched.
- Migrations: `git ls-tree origin/main …/db/migration/` tops out at V162, so V165 is free.

**Correctness probes I made myself (by reading)**

- **First-grant race.** `FOR UPDATE` on a missing row locks nothing, so two transactions can both insert credentials.
  The losing grant insert then raises 23505 and the whole transaction (its credential inserts too) rolls back, giving
  `LostRace`. The callback re-reads and reports `connected`. No orphan.
- **Concurrent refreshes without rotation.** Both match `startedFrom`. They serialise on the row lock, and the second
  deletes the access credential the first one wrote. No orphan.
- **State binding.** `DELETE … WHERE state AND user_id AND expires_at > now() RETURNING code_verifier` runs before any
  Google call. A state minted for an attacker's account and replayed in a victim's browser matches nothing.

**Gates (my own run, on HEAD 559501863)**

- Command:
  `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.googlesheets.* com.helio.infrastructure.persistence.RlsPolicyGuardSpec *V119OwnerFkMigrationSpec com.helio.api.routes.auth.* com.helio.domain.connectors.* *ConnectorCustomHeadersDoneWhenSpec *ConnectorEntityRoutesHeadersSpec"`
- Result: exit 0. `Total number of tests run: 1667`, `Suites: completed 119, aborted 0`,
  `Tests: succeeded 1667, failed 0, canceled 3`.
- Suites listed in the log:
  - all 10 HEL-492 suites (`GoogleSheets{GrantConcurrency,OAuthCallback,OAuthIdentity,OAuthStart,Redaction,RedirectUri,Rls,StatePredicate,TokenProvider}Spec`, `GoogleTokenClientSpec`);
  - `RlsPolicyGuardSpec`;
  - HEL-1717's `ConnectorAuthShapeSpec`, `ConnectorHeadersSpec`, `ConnectorCustomHeadersDoneWhenSpec`,
    `ConnectorEntityRoutesHeadersSpec`, plus the rest of `domain.connectors`.
- Log: `/home/matt/Development/helio/.concertino/runs/HEL-492/evidence/.concertino/scratch/HEL-492/skeptic-final-2/sbt.txt`
- No sbt/java process for this lane is left running (`ps` count 0).
- What I did not re-run, and why I accept it:
  - **Pre-commit hook steps and frontend jest.** I rely on evaluation-3's persisted logs in `scratch/HEL-492/eval3/`.
    Our diff has no frontend file, and the merged frontend files are HEL-1717's, already reviewed on main.
  - **The top-level `com.helio.api.*Spec` set (608/608).** Also from evaluation-3.

### Verdict: CONFIRM

### Non-blocking notes

- `evaluation-3.md` is untracked in the worktree (`git status`: `?? …/evaluation-3.md`). Commit it along with this
  report.
- V163 and V164 belong to other lanes and are not on main yet. If V165 merges first, the later lanes must merge from
  main before landing. Otherwise Flyway (no `outOfOrder`) would refuse or ignore their lower version on a database
  already at V165. This is a driver sequencing note, not a defect here.
- Carried over: `mutations/mut-untrimmed-token-client.patch` still has a placeholder hunk header.
- Carried over: status and disconnect accept a PAT (design D2a). Revisit this if a read-only PAT scope is added.
