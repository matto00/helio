## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `5022e831f248195a7e4b9f9b471e0093aecffbf1` against the live-resolved base
`3a4d75ab35d546076805f97040af3e397b2266ba` (`resolve-review-base.sh`, exit 0). That base equals `origin/main`
after a fresh `git fetch`, so main has not moved.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/renumber-duplicate-v153-migration/HEL-1991`.
- **AC1 (one V153, the later migration becomes the next free version, content unchanged):**
  - `git diff -M100% --summary base...HEAD` shows
    `rename .../{V153__cap_api_token_expiry.sql => V154__cap_api_token_expiry.sql} (100%)`. A 100% rename
    means the content is byte-identical.
  - The worktree migration tail is V150, V151, V152, `V153__oauth_states_binding_and_pkce.sql` and
    `V154__cap_api_token_expiry.sql`.
  - `git ls-tree origin/main` has both V153 files and no V154, so V154 is the next free version.
  - HEL-1857's migration (merged first) keeps V153, which is the correct one to keep.
- **AC2 (every live reference renamed; archive kept as history):**
  - `git grep -E 'V153|V154|cap_api_token_expiry'`, excluding the archive and this change, finds two hits:
    - CLAUDE.md:199, the `/api/tokens` line, now says "migration V154 capped every existing PAT". The diff
      changes only that token.
    - `OAuthStateRepository.scala:60` ("issued before V153") refers to the OAuth migration, so keeping it is
      correct.
  - A targeted grep for `"153"`, `V_?153`, `version...153` and `token.?expiry` across backend main and test,
    scripts, e2e, docs and `openspec/specs` found nothing else.
  - Nothing in `.github`, `scripts` or `.husky` enumerates migration filenames or checks them for immutability.
    The only migration file read by path in tests is V144, which is unaffected.
- **AC3 (fresh DB migrates through both; the cap works as a role that does not bypass RLS):**
  - I ran `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.infrastructure.persistence.FlywayNonSuperuserMigrationSpec"`
    myself (2026-12-06 10:53 PST). The log shows `Migrating schema "public" to version "154 - cap api token expiry"`
    and `Successfully applied 32 migrations ... now at version v154`. Result: 1 succeeded, 0 failed,
    hel1468-guard failed=0. The committed red evidence shows the same spec failing on the base with
    `Found more than one migration with version 153`, so this is a real red-to-green.
  - Lane DB `helio_hel1991` `flyway_schema_history` (read-only): rows 150 to 154 are present, including
    `153 oauth states binding and pkce` and `154 cap api token expiry`, all `success = t`.
  - I re-ran the executor's RLS probe (`.concertino/scratch/HEL-1991/rls_probe.sql`) on the lane DB as a
    NOSUPERUSER NOBYPASSRLS table owner under ENABLE+FORCE RLS.
    - Red mutation (no NO FORCE bracket): `ERROR: unrecognized configuration parameter "app.current_user_id"`,
      and nothing is capped.
    - The committed V154 file, run with `\i`: `UPDATE 3`. The far, no-expiry and +400d rows go to 365 days,
      the +30d row is untouched, and `relforcerowsecurity = t` afterwards.
    - The probe's `\echo` line hits a cosmetic "unterminated quoted string" error from the apostrophe in
      "git-mv'd". That error does not affect the probe's statements.
    - The probe schema and role were dropped at the end.
  - Shared DB `helio` (one read-only SELECT): no 150 to 159 rows, so neither V153 was applied there. Nothing
    needs reporting under the ticket's agent note.
- **AC4 (main CI green):** this can only be observed after the merge.
  - On the branch, the cause of the red (Flyway's duplicate-version refusal) is gone.
  - The change has no other code or contract effect.
  - The executor's sharded full backend run (`evidence/backend-test-shards.txt`, 13830 tests, 0 failed) is a
    claim I did not re-run in full. The evaluator independently ran a 1245-test shard covering persistence
    and auth. My spec run covers the migration set.
  - My judgment is that the branch will turn main's backend and e2e jobs green, apart from the known flakes.
    Delivery has to record the run id.
- **Iron Laws:** red evidence was committed (c66c1258f) before the fix (5022e831f). The root cause (two
  lanes each took "next free V" before the other merged) is probe-confirmed by the Flyway error text.
- **UI:** no frontend changes, so this step is N/A.

### Verdict: CONFIRM

### Non-blocking notes

- Follow-up triage, already named in the ticket: a merge-time guard that fails when a migration version on
  the branch also exists on the target. Today the only defence is the lane-constraint manual re-check.
- The shard in `backend-test-shards.txt` that ran 602 s should be split further on any re-run (C5).
- Merge guard reminder: re-check `git ls-tree origin/main backend/src/main/resources/db/migration/` for V154
  immediately before the merge.
