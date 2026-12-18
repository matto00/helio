## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `68d7c4f8ba216997bc1092d800438b7968758aa7` (cycle-2 commit on top of `abf1d568b`). The base resolved live is
`b6cbf00bdaf5256a1fa9d919a26450d201fec7ef` (origin/main, the branch is not behind). The working tree is clean. I re-read
the diff `abf1d568b..HEAD` and checked every claim myself. Raw logs: `/home/matt/Development/helio/.concertino/scratch/HEL-492/eval2/`.

### Phase 1: Spec Review — PASS
Issues: none. The five change requests from evaluation-1 are resolved:
1. **The SQL user predicates are now tested without RLS.** New `GoogleSheetsStatePredicateSpec` runs on a `DbContext` whose
   pools are both the superuser datasource. Its first test asserts the premise (`rolsuper = true`, and user A's context
   sees user B's row). It then proves that consume refuses another user's state and leaves the row, and that the prune
   leaves other users' expired rows.
2. **One redirect URI for both legs.** `GoogleSheetsWiring.scala` trims the value once (`redirectUri`) and uses it for the
   consent config and the default token client. `GoogleSheetsRedirectUriSpec` builds the real production client against
   a local token server, configures `RedirectUri + "\n"`, and asserts the consent URL's `redirect_uri` and the exchange
   form's `redirect_uri` are both the trimmed value.
3. **The status response is typed and has a contract.** `GoogleSheetsGrantStatusResponse` is added to `AuthProtocol.scala`,
   with `schemas/auth/google-sheets-grant-status-response.schema.json`. `check:schemas` passes. Both status tests now
   validate the body against the schema, and the wire shape is unchanged: `{connected:false}` still has no other key,
   because spray omits `None`.
4. **The 503 docs are corrected.** The api-contract skill and `pr-body-draft.md` now say only start and the callback
   answer 503, and that status and disconnect keep working. This matches the code and the spec delta.
5. **The inline qualifier is removed** (`GoogleSheetsRedactionSpec.scala`).

The new `GoogleSheetsSettings.tokenEndpoint` test seam cannot be set from config in production.
`git grep tokenEndpoint -- backend/src/main` shows it is read only in `GoogleSheetsWiring`. `Main.scala` is unchanged
since `abf1d568b` and builds `GoogleSheetsSettings(redirectUri = sys.env.get("GOOGLE_SHEETS_REDIRECT_URI"))` only.
Constraints C1–C5 are still honoured.

### Phase 2: Code Review — PASS
Gates (my own runs, on HEAD):
- **Pre-commit hook:** all 35 non-lint steps pass (`hook/step-*.txt`), including `check:schemas`, `check:scala-quality`,
  `format:check` and `check:openspec`. `npm test` passes: root 1,384/1,384 and frontend 13,411/13,411. `frontend/` and the
  lockfile are unchanged since my cycle-1 `npm ci` in this worktree. Root `eslint .` has 24 errors in 9 files, all under
  gitignored `scripts/concertino/`, and none elsewhere. So the `git commit -n` is disclosed in the commit message and its
  stated reason is accurate (CON-185).
- **Backend re-run.** The diff since `abf1d568b` touches main code in four places only: `GoogleSheetsWiring`, one
  `AuthProtocol` case class plus its format, the status route and `GoogleSheetsSettings`. Repository and Main code are
  unchanged. Cycle 1's 8-shard full suite (13,648 passed) already covers everything else. I re-ran the suites that build
  the route tree or use these types:
  - `googlesheets.*` (all 9 specs) + `api.routes.auth.*` + `api.http.*` + `RlsPolicyGuardSpec` + `V119OwnerFkMigrationSpec`
    + `FlywayNonSuperuserMigrationSpec` + `ApiRoutesLoginOwnershipSpec`: 729/729 (`sbt-targeted.txt`).
  - Every top-level `com.helio.api.*Spec`, the suites that construct `ApiRoutes`: 352/352 (`sbt-api-toplevel.txt`).
- **Mutations** (my runs, in a throwaway `git worktree add --detach` at HEAD, removed afterwards). Each was applied alone
  and fails exactly its target test:
  - the executor's committed `mut-consume-predicate.patch`: "refuse to consume another user's state" fails;
  - `mut-prune-predicate.patch`: "prune only the issuing user's expired states" fails;
  - the token client given the untrimmed URI: the RedirectUriSpec test fails. I used my own patch here, because the
    committed `mut-untrimmed-token-client.patch` has a placeholder `@@ -1,1 +1,1 @@` hunk header and does not apply
    with `git apply`.

  The executor's in-place edits were reverted: `GoogleSheetsGrantStateRepository.scala` and `GoogleSheetsWiring.scala`
  match the reviewed code, `git diff abf1d568b HEAD -- backend/src/main/scala/com/helio/infrastructure` is empty, and the
  tree is clean.

  Persisted evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-492/evidence/.concertino/scratch/HEL-492/eval2/mut-mut-consume-predicate.txt`,
  `.../mut-mut-prune-predicate.txt`, `.../mut-mut-untrimmed.txt`, `.../mut-untrimmed.patch`.

- **Quality:** no new inline qualifiers. Files stay within budget: the fixture is 283 lines, `AuthProtocol.scala` 136, and
  `GoogleSheetsWiring.scala` and the routes file are well under 400. The test seam is narrow and documented. There is no
  dead code. Removing the `spray.json._` import from the routes file is correct, because the file no longer uses it.

### Phase 3: UI Review — N/A
There is still no `frontend/**`, `schemas/**`-driven UI or `openspec/specs/**` change. The one `schemas/**` file only
documents a backend response that no frontend reads yet: `git grep googleSheets -- frontend/src` finds 0 hits. That
response is validated in the route spec. Nothing is rendered.

### Overall: PASS

### Non-blocking Suggestions
- `mutations/mut-untrimmed-token-client.patch` has a placeholder hunk header (`@@ -1,1 +1,1 @@`) and does not apply
  with `git apply`. Regenerate it with `git diff` so the artifact reproduces its red run.
