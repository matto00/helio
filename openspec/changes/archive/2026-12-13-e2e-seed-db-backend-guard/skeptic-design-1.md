## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD fda8dbe48e5c5fb0192e76372fbb832882564539 (change dir untracked: ticket.md, proposal.md, design.md,
tasks.md, specs/e2e-seed-database-guard/spec.md).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` → `READY ... branch=task/e2e-refuse-foreign-seed-db/HEL-2049`.
- **Current db.cjs behaviour** (`e2e/support/db.cjs:16,40-54`): `dbConnection()` reads `process.env.DATABASE_URL ??
  backend/.env DATABASE_URL`, same for DB_USER/DB_PASSWORD; `psql(sql, label, connection = dbConnection())` at :65.
  The design's description of current state is accurate.
- **Probe (1), RLS on `users`**: no migration enables RLS on `users` (the full set of `ALTER TABLE ... ENABLE ROW LEVEL
  SECURITY` targets across `backend/src/main/resources/db/migration/*.sql` does not include `users`; no `POLICY ... ON
  users`). CI's role is `POSTGRES_USER: helio` (`ci.yml:707`), i.e. the image's superuser. So an
  `EXISTS (SELECT 1 FROM users WHERE id = ...)` guard is admitted for any role with SELECT on `users`; the design's RLS
  hedge in D2/Risks is moot (non-blocking, see notes). D1 + D2 do satisfy AC1 for seeding: D1 removes the silent
  `.env` path, D2 detects a set-but-wrong URL in the same session before caller SQL runs. Cleanup: the teardown's
  `buildUserDeleteSql` exact-id/email check already aborts on a foreign DB, and D1 removes its silent source — sound.
- **Probe (2), CI env**: `ci.yml:717-720` and `e2e-slow.yml:46-49` set `DATABASE_URL`/`DB_USER`/`DB_PASSWORD` at JOB
  level; the only step-level `env:` on the Playwright steps (`e2e-slow.yml:66-67`, HELIO_E2E_SLOW) merges, it does not
  replace; `scripts/e2e-shard/commands.mjs:90` spawns `npx playwright test` with no `env` option, so it inherits.
  Claim confirmed: no workflow change needed.
- **Probe (3), callers of db.cjs / userCleanupRun.cjs**: repo-wide grep (excluding node_modules) finds callers the
  design does NOT list — see Change Requests 1-2. The six direct-psql specs and three seeds listed are correct and
  complete within `e2e/`.
- **Probe (4), smaller change**: D1 alone removes the incident's cause (HEL-2030: URL unset → `.env`), but AC1 asks
  for refusal whenever the connected DB is not the backend's, which D1 cannot detect for a stale/wrong export. D2 is the
  cheapest mechanism that detects it without a disclosing endpoint (alternatives in D1 are correctly rejected). I do
  not find a smaller change that meets AC1.
- **AC coverage**: AC1 → D1/D2, tasks 2.x/3.x; AC2 → D4, tasks 1.1/4.2 (red first per C12); AC3 → D5, task 5.1.
  No scope drift beyond the ACs. No contract/schema impact (test tooling only) — correct that no API delta is planned.

### Verdict: REFUTE

### Change Requests

1. **Caller inventory is incomplete; two direct `psql` callers outside `e2e/` are missing and would break or go
   vacuous.** `helio-mcp/scripts/movePanelsSeam.ts:28,216` and `helio-mcp/scripts/layoutPreconditionSeam.ts:30,241`
   `require("../../e2e/support/db.cjs")` and call `psql(sql, "seam verify")`. Add both to design.md "Callers",
   proposal Impact and task 3.2, and decide their treatment explicitly:
   - Their `psql` type is asserted with an `as` cast (`as { psql: (sql: string, label?: string) => string[] }`), so a
     changed signature or a new `db.d.cts` will NOT be caught by `tsc`; the design's "TypeScript callers stay typed"
     does not reach them. Task 3.2 must update these casts (or replace them with the typed import) and its verify step
     must be a repo-wide grep, not `e2e/`-only.
   - Their `psql` call is a post-delete absence check (`SELECT count(*) FROM users WHERE id = <just-deleted id>`,
     expecting `0`). Anchoring it to that user always refuses; declaring it unanchored makes it vacuously green on a
     foreign database (count is 0 there too). State which form they use and how the absence check stays meaningful
     (e.g. run an anchored existence check before the delete, then the unanchored count after).
   - Their usage headers (`BASE_URL=... npx tsx scripts/...Seam.ts`, both files' line 3-4) say only `BASE_URL` is
     needed; after D1 they also need `DATABASE_URL`. Include them in task 5.1.
2. **`userCleanupRun.cjs` consumers outside `e2e/` are not listed.** `scripts/landing-captures/run.mjs:121` and the two
   seams above call `deleteUsersAndFolders`, which inherits D1's env-only rule. Name them in the Impact list and update
   `scripts/landing-captures/run.mjs`'s usage line (:3, which names only `HELIO_API_BASE_URL`/`HELIO_BASE_URL`) to
   require `DATABASE_URL`.
3. **The Risks bullet "grep confirms no current caller does that" (a psql call after the user is deleted) is false** —
   both seam scripts do exactly that (CR1). Correct the claim and tie it to CR1's decision.
4. **D2's claim "the direct specs have the registered user's id or email in scope" does not hold for the anchor as
   specified (a UUID user id).** `hel1631-draft-mode-burst-discard-save.spec.ts:149-151` has the email only;
   `hel1899-rest-form-pagination.spec.ts:78-84` (`storedConfig(id)`; the test discards `registerAndLogin`'s result at
   ~:93), `hel1907-edit-source-settings.spec.ts:48-53` (`storedConfig(id)`) and `hel2010-source-warning-spacing.spec.ts:46`
   (inside a request-only helper) have no user id in scope. Specify the mechanism (e.g. `currentUserId(request)` from
   `e2e/support/auth.ts:71`, threaded into the helper) and forbid resolving the anchor id through an unanchored psql
   lookup by email, which would read the id from the very database being checked and defeat the guard.

### Non-blocking notes

- Replace the RLS hedge in D2 and Risks with the verified fact: `users` has no RLS and CI's `helio` is the postgres
  image superuser; the executor still proves the guard on the lane DB.
- D4's probe "call `seedPipelineRuns`" from a node script: the seeds are `.ts` (`e2e/support/homeSeed.ts`); plain
  `node` cannot import them. Say whether the probe uses `tsx` or calls `db.cjs` `psql` with the same anchored form the
  seed uses.
- `e2e/support/userCleanup-selftest/scrub.mjs:18` calls `db.psql("SELECT 1;", "selftest", {...})` positionally; it is
  covered by "the selftests" in 3.2, but name it so the signature change does not miss it.
