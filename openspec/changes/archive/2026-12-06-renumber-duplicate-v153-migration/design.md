## Context

See proposal.md - Why. On origin/main 3a4d75ab3, `backend/src/main/resources/db/migration/` holds
`V153__oauth_states_binding_and_pkce.sql` (HEL-1857, d897332a8, merged first) and `V153__cap_api_token_expiry.sql`
(HEL-1858, 3a4d75ab3, merged second); V152 (`login_attempts`) precedes them and no V154 exists. Flyway 10.20.1
(`backend/build.sbt`) fails resolution with `Found more than one migration with version 153` before applying anything,
so every Flyway consumer (Main boot, the test harness, the e2e backend) fails.

The HEL-1858 file is an RLS-bracketed data update (`ALTER TABLE api_tokens NO FORCE ROW LEVEL SECURITY; UPDATE ...;
ALTER TABLE api_tokens FORCE ROW LEVEL SECURITY;`), the V117 pattern. MISTAKES.md "RLS policies never run in dev or
CI": dev/CI connect as superuser (BYPASSRLS), prod Flyway runs as the non-bypassing `helio` table owner. HEL-1858
proved the bracket with a probe as a NOSUPERUSER NOBYPASSRLS owner role
(`openspec/changes/archive/2026-12-06-session-only-api-token-management/evidence/migration-rls-probe-5.3.txt`).

## Goals / Non-Goals

**Goals:** one migration per version on main; the HEL-1858 cap still applies, as a non-bypassing owner, at its new
version; live references name the new version.

**Non-Goals:** a merge-time duplicate-version guard (follow-up triage only); any SQL change; editing archived changes.

## Decisions

1. **Rename the later merge (HEL-1858) to V154, not the earlier one.** The ticket names it; HEL-1857's V153 merged
   first and its comment in `OAuthStateRepository.scala:60` ("A row issued before V153") already refers to it.
   Alternative (renumber the OAuth file) would also require changing that comment and contradicts the AC.
2. **`git mv`, byte-identical content.** Flyway checksums the file content; keeping it identical means the only
   difference between V153-as-HEL-1858 and V154 is the version. Proven by `git diff -M100% --stat` /
   `git show --find-renames=100%` showing a pure rename (similarity index 100%) and equal blob SHAs.
3. **Ordering V153 OAuth then V154 token cap is safe.** The two touch disjoint tables (`oauth_states` vs
   `api_tokens`); neither depends on the other, so applying the cap after the OAuth migration changes nothing.
4. **Version chosen at the last moment.** V154 unless origin/main gains a migration first; the executor re-checks
   `git ls-tree origin/main backend/src/main/resources/db/migration/` before committing, the orchestrator again after
   the last merge from main and before the final gate, and the auditor immediately before merging.
5. **Doc reference.** CLAUDE.md's `/api/tokens` line "migration V153 capped every existing PAT" becomes V154. A
   re-grep (`V153`, `cap_api_token_expiry`, outside `openspec/changes/archive`) is the completeness proof.

## Verification plan

- **Red (before the rename):** Flyway `migrate` against a fresh lane DB `helio_hel1991` on the unchanged tree fails
  with `Found more than one migration with version 153`; captured as `.txt` and committed before the rename.
- **Green:** after the rename, a freshly dropped-and-recreated lane DB migrates through V153 and V154;
  `flyway_schema_history` shows version 153 = `oauth states binding and pkce`, 154 = `cap api token expiry`.
- **RLS:** reuse HEL-1858's probe method on the lane DB: a NOSUPERUSER NOBYPASSRLS role owning `api_tokens`, seeded
  rows (NULL expiry, +400 days, +30 days), run the V154 file's exact bytes as that role; the first two are capped to
  now()+365 days, the third untouched, no error. Mutation: the same body without the NO FORCE bracket fails or caps 0
  rows (red). Ownership restored after; the shared `helio` DB never touched.
- **Suite:** full backend `testFull` in shards (each under the 600 s tool timeout). The suite runs on per-spec
  EmbeddedPostgres, not the lane DB; `FlywayNonSuperuserMigrationSpec` (V1 to latest as a non-superuser owner) is an
  in-suite red/green: red on the unchanged tree, green after the rename. The lane-DB red/green uses a boot via
  `start-servers.sh` with the lane `DATABASE_URL` exported in the same command. Frontend/e2e are unaffected by the
  diff and covered by PR CI. AC4 (main CI green) is observed after merge; Delivery records that run id.

## Risks / Trade-offs

- [A DB already applied the HEL-1858 file as V153] → Flyway would report a checksum mismatch for 153 on that DB.
  Prod has applied neither; the shared dev DB is reported at V146 (read-only check only, never repaired). Lane DBs
  are disposable.
- [Another lane merges a V154 first] → Decision 4's re-checks; renumber to the next free version if so.

## Planner Notes

- Self-approved: rename target V154; no spec delta (`skip_specs: true`), as no behavior changes.
- The merge-time guard is raised in follow-up triage at Delivery, not built.
