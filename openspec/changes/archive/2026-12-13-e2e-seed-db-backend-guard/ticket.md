# HEL-2049: e2e: refuse to seed a different database from the backend under test

## Description

The e2e database helpers in `e2e/support/db.cjs` fall back to `backend/.env` when `DATABASE_URL` is not set in the Playwright process. That file points at the shared dev database. When the servers under test run on a throwaway database, the seeds then write to a different database from the one the backend reads.

This happened during HEL-2030's final review. Two `homeSeed` inserts went to the shared dev database. Both failed on a foreign key and rolled back, so nothing was written. A seed with no foreign key to a throwaway-only row would have committed into the shared database. A spec could also pass or fail for the wrong reason, because its seed never reached the backend under test.

`e2e/support/userCleanupRun.cjs` and `e2e/README.md` refer to the same fallback.

## Acceptance criteria

- [ ] The e2e seeding and cleanup helpers fail loudly, before writing anything, when the database they would connect to is not the one the backend under test uses. For example, they compare against an explicit `E2E_DATABASE_URL` or the backend's configured URL, rather than silently reading `backend/.env`.
- [ ] A test or probe shows the helper refusing when `DATABASE_URL` is unset and the backend runs on a different database (red), and passing when they match (green).
- [ ] `e2e/README.md` documents how the helpers pick their database.

origin_kind: followup
origin_ticket: HEL-2030
