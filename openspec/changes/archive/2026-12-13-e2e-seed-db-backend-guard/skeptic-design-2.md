## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD fda8dbe48e5c5fb0192e76372fbb832882564539. The change dir is untracked: ticket.md, proposal.md,
design.md, tasks.md and specs/e2e-seed-database-guard/spec.md.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/e2e-refuse-foreign-seed-db/HEL-2049`.
- **Round-1 CRs are addressed in the artifacts:**
  - CR1/CR2: the callers outside `e2e/` are now in design Context, proposal Impact and task 3.3. A repo-wide
    `git grep -n "db.cjs\|userCleanupRun.cjs"` (archive excluded) gives exactly the listed set: the six direct specs,
    the three seeds, `userCleanupRun.cjs`, `userCleanup.ts` (through `deleteRegistryRun`), the selftest harness/uploads,
    `prune-orphan-conversation-folders.mjs:102`, `movePanelsSeam.ts:22,28`, `layoutPreconditionSeam.ts:24,30` and
    `landing-captures/run.mjs:121`. Nothing is missing.
  - CR3: the false "no caller queries after delete" claim is gone. The Risks entry now names the two seams. D2 adds a
    prove-then-declared-unanchored pattern for them (`movePanelsSeam.ts:216` is a `count(*)` after the delete, confirmed).
  - CR4: D2 now names the anchor source (`currentUserId(request)`, `e2e/support/auth.ts:71`, confirmed to exist and
    call `GET /api/auth/me`) and forbids reading the anchor id over the helper's own connection. I confirmed the
    scope claims: `hel1631-…-burst-discard-save.spec.ts:149-151` has only the email in a subquery, and
    `hel1899:80/93`, `hel1907:50/63` and `hel2010:46` discard `registerAndLogin`'s result. `hel2075:51` and `hel2096:32`
    already call `currentUserId`.
  - Round-1 non-blocking notes are folded in: the RLS fact is in D2/Context, the probe is plain `node` calling `db.cjs`
    (no `tsx`), and `scrub.mjs:18` is named.
- **Current-state claims**: `e2e/support/db.cjs:16` `ENV_FILE = resolve(__dirname, "../../backend/.env")`, and
  `:40-54` `dbConnection()` does `process.env.DATABASE_URL ?? file.DATABASE_URL`. `:65` is
  `psql(sql, label, connection = dbConnection())`. `userCleanupRun.cjs:33-45` has a default `psql` wrapper plus
  `readBackendEnv()` for the uploads root. `application.conf:17` is `url = ${?DATABASE_URL}`. `ci.yml:707,717-719`
  shows the `helio` superuser with job-level `DATABASE_URL`/`DB_USER`/`DB_PASSWORD`. All accurate.
- **`users` RLS**: no `ENABLE/FORCE ROW LEVEL SECURITY` on `users` and no `CREATE POLICY … ON users` in any migration.
  The grep over `backend/src/main/resources/db/migration/` returned zero hits. Design D2 is correct that `users` has
  no RLS.
- **The worktree's `backend/.env` exists.** I only ran a `test -e` existence check; I did not read the file. The
  design (Context, Why) and the ticket say this file names the shared dev DB.
- **AC coverage**: AC1 is covered by D1/D2 and tasks 2.x/3.x. AC2 is covered by D4 and tasks 1.1/4.2. AC3 is covered
  by D5 and task 5.1. No API or schema delta is needed, because this is test tooling only. There is no scope drift.
- **Mechanism soundness**: a guard prepended on the same psql stdin under `ON_ERROR_STOP=1` does stop the caller's SQL
  in the same session. Teardown already aborts on a foreign DB (`buildUserDeleteSql` exact id/email). D1 removes the
  silent source. I know of no smaller change that meets AC1.

### Verdict: REFUTE

### Change Requests

1. **The planned red probe would connect to the shared dev DB, and as written it may write there.** D4 says "Red
   first: the same probe run against main's `db.cjs` shows (1) connecting to the `.env` database instead of refusing".
   "The same probe" is the seed-shaped write. With the URL unset, unchanged `db.cjs` resolves the worktree's
   `backend/.env`. That file exists, and the artifacts themselves say it names the shared dev DB. So red case (1) would
   at least open a session on `helio`, which breaks C14 ("Never touch the shared dev DB `helio`"). If the executor
   follows D4 literally, it would also run the write there and reproduce the HEL-2030 incident on purpose. Task 1.1
   says only "show only `SELECT current_database()`", so D4 and task 1.1 disagree about whether case (1) writes.
   Required revision to D4 and task 1.1: the red run must not connect to `helio` at all. A workable mechanism:
   `ENV_FILE` is resolved relative to `__dirname` (`db.cjs:16`). Copy main's unchanged `db.cjs` into a scratch tree,
   for example `.concertino/scratch/HEL-2049/red/e2e/support/db.cjs`, and put a probe-written fixture
   `red/backend/.env` beside it that names only `helio_hel2049_other` with `DB_USER=$USER`. Then run red case (1) with
   the URL unset. It should show that the helper silently connects to the database the file names
   (`current_database()` = `helio_hel2049_other`) and that the seed-shaped write lands there (row count goes up). That
   is the incident's exact red, with no session on `helio`. Also state explicitly that no probe step, red or green,
   ever runs with the worktree's real `backend/.env` reachable by an unchanged `db.cjs`.
2. **Task 3.1 contradicts the design about RLS.** Task 3.1 says the guard "works under the `users` RLS policy for both
   a superuser and a non-BYPASSRLS role". D2/Context say, correctly as verified above, that `users` has no RLS. Reword
   3.1 to match D2: a plain `SELECT` on `users`, proven on the lane DB. Otherwise an executor may go looking for, or
   add, a policy that does not exist.

### Non-blocking notes

- Add an explicit task step to drop `helio_hel2049_other` (and any fixture `.env` under scratch) once 4.2 is done.
  C14 requires the second throwaway DB to be dropped, but no task says so.
- The seam scripts' post-delete check is already preceded by `deleteUsersAndFolders`, whose
  `buildUserDeleteSql` aborts on a foreign DB. So a successful delete already proves the connection. The
  extra anchored `SELECT 1` before the delete in D2 is harmless belt-and-braces; the executor may cite either.
- The guard should be a statement that produces no output under `-q -At` (for example a `DO` block that raises), so
  that callers indexing `psql(...)[0]` (`hel1631:149`, the seams) do not get a guard row as their first line. This is
  an implementation detail, but worth one sentence in D2.
