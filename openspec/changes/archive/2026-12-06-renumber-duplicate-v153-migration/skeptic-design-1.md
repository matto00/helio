## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD = origin/main = 3a4d75ab35d546076805f97040af3e397b2266ba (fetched live). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **The defect is real and exactly as described.** `git ls-tree origin/main backend/src/main/resources/db/migration/`
  shows V150, V151, V152, `V153__cap_api_token_expiry.sql`, `V153__oauth_states_binding_and_pkce.sql`, and no V154.
  The latest two commits are d897332a8 (HEL-1857) and then 3a4d75ab3 (HEL-1858), so HEL-1858's file is the later
  merge, which matches Decision 1 and AC1.
- **The reference enumeration is complete.** `git grep -I -e V153 -e cap_api_token_expiry -e oauth_states_binding
  origin/main -- ':!openspec/changes/archive'` returns two hits: CLAUDE.md:199 ("migration V153 capped every
  existing PAT", which refers to the token cap and must change) and OAuthStateRepository.scala:60 ("A row issued
  before V153", which refers to the OAuth migration and stays). A wider grep for `\b153\b`/`V15[2-4]` in
  backend/src, e2e, scripts, .github, docs, schemas, openspec/specs, MISTAKES.md and CONTRIBUTING.md finds only
  unrelated hits (fixture data, line numbers, HEL-153, V152 comments). No test pins the cap migration by version:
  every `.target(...)` in the test tree is 118 or lower. Phrase greps ("api token expiry", "token expiry cap") return
  nothing.
- **Byte-identical rename is the right mechanism.** The V153 cap file (read from origin/main) is a self-contained RLS
  bracket (`NO FORCE` / `UPDATE api_tokens` / `FORCE`). It touches only `api_tokens`; the OAuth file only adds columns
  to `oauth_states`. Decision 3 (order-independence) holds.
- **The planned red is a real red.** Flyway resolves every migration before applying any, so on the unchanged tree any
  `migrate()` (Database.initApp at boot, every EmbeddedPostgres spec) fails with the duplicate-version error. Only
  the rename removes that failure, so the red-then-green pair isolates the fix.
- **The RLS plan is sound and not vacuous.** HEL-1858's probe
  (`openspec/changes/archive/2026-12-06-session-only-api-token-management/evidence/migration-rls-probe-5.3.txt`)
  used seeded NULL/far/near rows as a NOSUPERUSER NOBYPASSRLS owner, with a red mutation (no bracket raises a
  `current_setting` error). The plan repeats that probe with seeded rows and a mutation. Seeding matters here: the
  in-suite `FlywayNonSuperuserMigrationSpec` runs the whole chain as a non-superuser owner, but its fixture
  (`hel904-real-dump.sql`) has 0 `api_tokens` rows, so it executes the cap UPDATE over zero rows and could not prove
  the cap on its own.
- **Scope.** The plan is one rename plus one doc line and covers AC1 to AC3. It does not build the merge-time guard,
  which the ticket says to defer. No contract or schema delta is needed, so `skip_specs: true` is justified.

### Verdict: CONFIRM

### Non-blocking notes

1. **Wrong claim about where the suite runs.** Design "Suite" and task 2.3 say "testFull in shards against the lane
   DB". The backend suite runs on per-spec EmbeddedPostgres (zonky `embedded-postgres` 2.0.7, `% Test` in
   build.sbt), not on `DATABASE_URL`. The suite is still the right gate, and it already contains a natural red/green:
   `FlywayNonSuperuserMigrationSpec` migrates V1 to latest as a non-superuser owner. On the unchanged tree it fails
   with the duplicate-version error; after the rename it passes. Use it as an in-suite red/green alongside the
   lane-DB evidence, and correct the wording so the evaluator does not look for lane-DB usage that cannot exist.
2. **The lane-DB migrate method is not specified (tasks 1.2 and 2.1).** Flyway runs only inside `Database.initApp`
   (Main boot) and inside specs. The lane constraints forbid a bare `sbt run`. So the lane-DB red and green should
   come from `start-servers.sh` with the lane `DATABASE_URL` exported in the same command, reading the backend log for
   the Flyway message and `flyway_schema_history` afterwards. Alternatively, rely on note 1's spec for red/green and
   keep the lane DB for the psql RLS probe only. State the method in the evidence file.
3. **The shared-DB V146 claim has no task.** Design "Risks" says "the shared dev DB is reported at V146" with no
   evidence, and the ticket asks for a report if `helio` holds a V153 row. Either add a read-only check (a
   `SELECT version FROM flyway_schema_history WHERE installed_rank > ...`, no writes) or label the claim as unverified
   in the delivery notes.
4. **AC4 (main CI green) has no task.** This is expected, since it is observed after the merge, but the
   orchestrator's Delivery step should record the post-merge main CI run id as the evidence.
5. **RLS probe detail.** If the probe changes the owner of the real `api_tokens` on the lane DB (rather than using a
   throwaway schema copy, as HEL-1858 did), restore ownership before any later step reuses that DB. Record
   `relforcerowsecurity = t` after the green run, as HEL-1858 did.
