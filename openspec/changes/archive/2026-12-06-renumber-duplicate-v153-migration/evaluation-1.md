## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `5022e831f248195a7e4b9f9b471e0093aecffbf1` against a live-resolved base `3a4d75ab35d546076805f97040af3e397b2266ba`
(the same as `origin/main` after a fresh `git fetch`).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (one V153; the later merge becomes the next free version with unchanged content): `git diff -M` shows
  `V153__cap_api_token_expiry.sql => V154__cap_api_token_expiry.sql`, similarity index 100%. Blob at base
  (`3a4d75ab3:...V153__cap_api_token_expiry.sql`) and at HEAD (`...V154__cap_api_token_expiry.sql`) are both
  `2ee60cf3f9e68f8eec2237d5c47567a0a1419f7b`. HEAD holds exactly V150, V151, V152, V153 (oauth, blob a2f9a51a, unchanged)
  and V154, and `uniq -d` over every migration version on HEAD prints nothing. origin/main (3a4d75ab3, just fetched) has no V154.
- AC2 (live references renamed, archive kept): my own `git grep` for `V153` / `cap_api_token_expiry` outside
  `openspec/changes/archive` and this change finds only `OAuthStateRepository.scala:60` ("A row issued before V153"),
  which describes the OAuth migration's `binding_hash` and is correctly kept. The one reference to the token cap
  (CLAUDE.md `/api/tokens` line, "migration V153 capped every existing PAT") now says V154. A wider grep for
  `version 153`, `"153"`, `= 153` in backend main/test Scala, scripts, e2e, docs, schemas and frontend found no
  hard-coded latest-version assertion.
- AC3 (fresh DB migrates through both; the cap works as a non-bypassing owner): see Phase 2 (my own Flyway spec run
  and a lane-DB read). I did not re-run the RLS probe. The executor's evidence (`evidence/green-v154.txt` 2.2) shows
  the committed V154 file run via `\i` as a NOSUPERUSER NOBYPASSRLS owner: UPDATE 3, +30d row untouched,
  `relforcerowsecurity = t` after, with a red mutation (no bracket: error, nothing capped). Because the file is byte-identical
  to HEL-1858's already-probed V153 (same blob), the RLS behaviour cannot have changed with the rename.
- AC4 (main CI green): this can only be checked after the merge. Delivery has to record the run id.
- Tasks 1.1-2.3 are all ticked and match the diff. No scope creep: the only code-tree changes are one rename and one
  CLAUDE.md line. No schema or API contract is affected. `skip_specs: true` is correct because no behaviour changes.
- CONSTRAINTS C1-C5: C3 holds (byte-identical, see above). C5: red evidence was committed in c66c1258f before the
  rename commit 5022e831f. C2: the lane DB `helio_hel1991` was used, and the shared DB got one read-only SELECT
  (recorded at V146, with no 153/154 rows). I read nothing that would show a C1 or C4 violation.

### Phase 2: Code Review — PASS
Issues: none.

Gates I ran fresh in WORKTREE_PATH. The backend matches `backend/**`, so I ran `sbt testFull`-equivalent shards. The
whole suite was not re-run, as the orchestrator directed.
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.infrastructure.persistence.FlywayNonSuperuserMigrationSpec"`: 1 test
  run, 1 succeeded, `All tests passed`. The log shows `Migrating schema "public" to version "153 - oauth states binding and pkce"`,
  then `"154 - cap api token expiry"`, then `now at version v154`. The executor committed red evidence for this same spec
  on the base tree ("Found more than one migration with version 153"), so this is a real red-to-green.
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.ApiToken* com.helio.api.routes.auth.* com.helio.infrastructure.persistence.*"`:
  143 suites, 1245 tests, 0 failed, 0 aborted, hel1468-guard failed=0 aborted=0 unreadable=0, 252 s. Every EmbeddedPostgres
  spec migrates V1 through V154, so this also re-proves the migration set resolves.
- Lane DB `helio_hel1991` (read-only SELECT): `flyway_schema_history` has 152 login attempts, 153 oauth states binding
  and pkce, 154 cap api token expiry, all `success = t`. This matches the executor's boot evidence.
- Prettier `--check` on CLAUDE.md and the change's markdown: all files pass. No frontend files changed, so the
  frontend gates do not apply.
- I did not re-run the rest of the full suite. That is the executor's 7-shard, 13830-test, 0-failed claim in
  `evidence/backend-test-shards.txt`, not my own evidence. The panels/patchsets/proposals/sources+root shard took 602 s,
  over the 600 s Bash timeout. The harness moved it to the background and it finished green by itself. Any future re-run
  should split that shard further (lane constraint C5).

Code-quality, DRY, type-safety, security and error-handling checks do not apply: the diff is a pure rename plus one doc line.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- Follow-up triage, as the ticket already raises: add a merge-time duplicate-Flyway-version guard. One way is a CI or
  pre-commit check that fails when two files under `db/migration/` share a `V<n>__` prefix.
- At merge, re-check `git ls-tree origin/main backend/src/main/resources/db/migration/` (lane migration merge guard) in case
  another lane lands a V154 first.
