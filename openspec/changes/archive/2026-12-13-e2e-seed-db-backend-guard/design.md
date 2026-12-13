## Context

See proposal.md (Why). Current state, verified on main fda8dbe48:

- `e2e/support/db.cjs` `dbConnection()` resolves `process.env.DATABASE_URL ?? backend/.env DATABASE_URL`, and the same
  for `DB_USER`/`DB_PASSWORD`; `psql(sql, label, connection = dbConnection())` runs `psql -q -At -v ON_ERROR_STOP=1 <url>`
  with the SQL on stdin and scrubs the URL/user/password from stderr.
- Callers: `support/homeSeed.ts`, `support/historySeed.ts`, `support/insightSeed.ts`, and six specs that import `psql`
  directly (`hel1631-draft-mode-burst-discard-save`, `hel1907-edit-source-settings`, `hel2010-source-warning-spacing`,
  `hel1899-rest-form-pagination`, `hel2075-audit-table-stable-widths`, `hel2096-shared-pipeline-schedule-sidelist`);
  `support/userCleanupRun.cjs` (run teardown, also `readBackendEnv()` for `HELIO_UPLOADS_ROOT`);
  `support/userCleanup-selftest/*` (incl. `scrub.mjs:18`, positional `psql` call);
  `scripts/prune-orphan-conversation-folders.mjs` (passes its own explicit connection; imports
  `credentialEnv`/`psql`/`scrubSecrets`).
- Callers OUTSIDE `e2e/` (design-gate round 1): `helio-mcp/scripts/movePanelsSeam.ts` (:28 import, :216 post-delete
  `psql(..., "seam verify")`) and `helio-mcp/scripts/layoutPreconditionSeam.ts` (:30, :241), both with an `as`-cast
  `psql` type that `tsc` will not check, and both calling `deleteUsersAndFolders`; `scripts/landing-captures/run.mjs:121`
  (`deleteUsersAndFolders`, usage line :3). All inherit D1 and must be updated with D2; their usage headers must
  name `DATABASE_URL` (and `DB_USER` when the URL has no credentials).
- `users` has no row-level security in any migration, and CI's `helio` role is the postgres image superuser
  (`ci.yml:707`), so a plain `SELECT` on `users` sees every row for every role the e2e helpers use.
- The backend reads `DATABASE_URL` from its environment (`application.conf` `url = ${?DATABASE_URL}`) or its `.env`.
  CI (`.github/workflows/ci.yml` e2e job, `e2e-slow.yml`) sets `DATABASE_URL: jdbc:postgresql://localhost:5432/helio`
  and `DB_USER: helio` at JOB level, so the backend and Playwright already share one value there.
- The teardown delete (`userCleanupCore.buildUserDeleteSql`) already aborts with nothing deleted unless every recorded
  id exists with its recorded email, so on a foreign database it already fails loudly; its only gap is the silent
  `.env` connection source.
- There is no backend endpoint that names its database, and none should be added (it would disclose infrastructure to
  any caller).

## Goals / Non-Goals

**Goals:** no e2e helper can silently pick the shared dev database; a helper whose URL points at a database other than
the backend's refuses before the caller's SQL runs; refusals carry no credentials; red/green evidence.

**Non-Goals:** changing the backend; adding any endpoint; changing CI secrets; changing the uploads-root resolution
(`readBackendEnv()` for `HELIO_UPLOADS_ROOT` is not a database value and stays — rename/narrow it only if that keeps
the reading of DB keys impossible); the prune script's own explicit-connection behaviour.

## Decisions

### D1. Connection from the process environment only

`dbConnection()` reads `E2E_DATABASE_URL ?? DATABASE_URL`, `DB_USER`, `DB_PASSWORD` from `process.env` only. No DB key
is read from `backend/.env`. Missing URL → throw a fixed message (e.g. `e2e db: no database URL: export DATABASE_URL
(the value the backend under test was started with) or E2E_DATABASE_URL`) before `execFileSync` is reached.
`E2E_DATABASE_URL` exists so a developer can point the helpers explicitly without changing the variable the backend
reads; it is optional and CI does not need it.

Alternatives: (a) keep the fallback but compare it with the backend's URL — impossible without reading `.env` or a
disclosing endpoint; (b) ask the backend over HTTP — no such endpoint, adding one discloses infrastructure;
(c) compare against `pg_stat_activity` connections — cannot attribute a connection to the backend under test when
several lanes share one Postgres. D1 is the smallest change that removes the incident's cause.

### D2. Anchor every test-scoped call to a backend-registered user

D1 alone does not catch a URL that is set but names another database (e.g. a stale export in the shell). Every seed
and every spec-level call already acts for a user the backend registered (seeds take `userId`; the direct specs have
the registered user's id or email in scope). `psql` gains a required anchor for test-scoped calls: the user id
(UUID-validated). The helper prepends, in the same psql stdin (so the same session, under `ON_ERROR_STOP=1`), a
guard statement that raises when no `users` row has that id; psql then stops before the caller's SQL. The raise text
is fixed and value-free (`e2e db: the backend under test's user is not in this database; the helpers are connected to
a different database from the backend`); the label is prepended by the thrown Error as today.

`users` has no RLS (see Context), so a plain `SELECT` on `users` is a correct check for every role used locally and
in CI. The guard prints nothing under `-q -At` (e.g. a `DO` block that raises when the row is missing), so callers
that read the first output line (`hel1631:149`, the seam scripts) still get their own rows. A test-scoped call with no anchor throws before spawning psql.

**Where the anchor id comes from.** It MUST come from the backend under test, never from the database being checked.
Seeds already take `userId`. Direct specs that lack it in scope (`hel1631` :149-151 has only the email; `hel1899`
:78-84, `hel1907` :48-53, `hel2010` :46 have no user id in the calling helper) obtain it from the backend with
`currentUserId(request)` (`e2e/support/auth.ts:71`, `GET /api/auth/me`) or from the registration response, and pass it
down. Looking the id up by email (or anything else) with a query on the helper's own connection is forbidden: it
reads the anchor from the very database being checked and defeats the guard. `hel1631`'s existing
`(select id from users where email = ...)` subquery stays only as part of the anchored call's own SQL, after the
guard has proved the database.

**Post-delete verification (seam scripts).** `movePanelsSeam.ts`/`layoutPreconditionSeam.ts` check that a just-deleted
user is gone; anchored to that user it would always refuse, and unanchored it passes vacuously on a foreign database.
Pattern: before the delete, while the user exists, make one anchored call (e.g. `SELECT 1` anchored to the user) that
proves this connection is the backend's database; the post-delete count is then a declared unanchored call
(`unanchored: "post-delete-verify"`) on that same, already-proven connection. A seam that cannot make the proving
call fails loudly.

Non-test-scoped callers declare it explicitly: the teardown (`userCleanupRun.cjs`, whose SQL already enforces the
exact-id/email all-or-nothing check), the selftests, the prune script (explicit connection), and the post-delete
verify above. The declaration is an explicit option (e.g. `{ unanchored: "run-teardown" }`), never an absent
argument. Because the seam scripts cast `psql`'s type, `tsc` will not catch a stale call: the "no caller left on the
old form" check is a repo-wide grep (`git grep -n "db.cjs\|userCleanupRun.cjs"` and every resulting `psql(` call).

API shape: replace the positional `(sql, label, connection)` with `(sql, { label, anchorUserId, connection,
unanchored })` or keep positional with an options object — executor's choice, but every caller updates and
TypeScript callers stay typed (a `db.d.cts` or JSDoc if needed for `tsc`).

Alternative: anchor on any backend-created id (pipeline, output). The user is the one id every caller has, and a
UUID collision across databases is not a realistic false pass.

### D3. No credential disclosure

All new messages are fixed strings plus the caller label. A selftest builds a connection with a URL carrying a
distinctive user, password and host, triggers both refusals (missing URL; anchor missing in a real throwaway DB), and
asserts none of those strings appear in the error message.

### D4. Evidence

- A node selftest under `e2e/support/` (next to `userCleanup-selftest/`), wired as an npm script, covering: URL unset
  refuses with no psql spawn (inject a spy/`execFileSync` seam or check the psql binary is never resolved),
  `backend/.env` present is ignored (point the helper's env-file path at a fixture or simply prove the code no longer
  references DB keys from it), `E2E_DATABASE_URL` wins, anchor refusal leaves the target unchanged, scrubbed text.
  DB-backed cases run only when a test DB URL is exported; state in the PR whether CI runs them.
- A live red/green probe recorded as evidence, a plain `node` `.mjs` script that calls `e2e/support/db.cjs`'s `psql`
  directly with a seed-shaped write (the `.ts` seeds cannot load under plain node; do not add `tsx`): backend started
  with `start-servers.sh` on `helio_hel2049`; register a user through the API; run the write with (1) URL unset → refuses, (2) URL = a second throwaway DB
  `helio_hel2049_other` (created with migrations applied or the `users` table present) → refuses, row counts in
  `helio_hel2049_other` unchanged, (3) URL = `helio_hel2049` → writes. Red first, WITHOUT ever letting an unchanged
  `db.cjs` reach the worktree's real `backend/.env` (it names the shared dev DB `helio`; opening a session there
  breaks C14 and a write would repeat HEL-2030): `db.cjs:16` resolves its env file as `../../backend/.env` relative to
  its own folder, so the red run uses a scratch copy of main's `db.cjs` (written with `git show fda8dbe48:e2e/support/db.cjs`
  into `.concertino/scratch/HEL-2049/redprobe/e2e/support/db.cjs`) beside a fixture
  `.concertino/scratch/HEL-2049/redprobe/backend/.env` that the executor authors itself and that names ONLY
  `helio_hel2049_other` (no credentials). With the URL unset, the red run shows the old helper silently connecting to,
  and writing into, whatever the file names (`helio_hel2049_other`), and the URL=other case writing there too; database
  names only via `SELECT current_database()`. No probe step, red or green, ever runs with the URL unset against the
  worktree's own `e2e/support/db.cjs` from before the D1 change.
- `helio_hel2049_other` and the scratch red-probe directory are removed at the end of task 4.2.
- Run the e2e specs that use the helpers (the three seed users + six direct specs, or a representative subset named in
  the PR) green on the lane DB with `DATABASE_URL` exported.

### D5. Docs

`e2e/README.md`: a "How the e2e helpers pick their database" section (env only, `E2E_DATABASE_URL` override, the
anchor guard, the lane recipe from C14, CI's job-level env), and fix the HEL-1301 cleanup paragraph and the HEL-2075
spec comment that describe the old fallback.

## Risks / Trade-offs

- [Local `npm run e2e` against the main-checkout backend now needs `DATABASE_URL` exported] → loud fixed message says
  exactly what to export; README documents it.
- [CI job-level env might not reach a step that overrides `env:`] → executor verifies each e2e step in `ci.yml` and
  `e2e-slow.yml` inherits `DATABASE_URL`/`DB_USER`; no workflow edit expected. If one is needed, it is minimal and named
  in the PR.
- [A caller that queries after its user is deleted] → the two helio-mcp seam scripts do exactly this; handled by the
  prove-then-declared-unanchored pattern in D2. Any other such caller found by the repo-wide grep uses the same
  pattern.
- [Callers outside `e2e/` silently break (cast types)] → repo-wide grep in task 3.2, and each seam/landing script's
  usage header names the env it now needs.

## Migration Plan

No data migration. Rollback is a revert.
