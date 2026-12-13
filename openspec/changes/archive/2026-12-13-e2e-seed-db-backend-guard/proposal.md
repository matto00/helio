## Why

`e2e/support/db.cjs` silently reads `backend/.env` (the shared dev database) when `DATABASE_URL` is not exported in
the Playwright process. A lane whose servers run on a lane-private database then seeds and queries a different
database from the backend under test (HEL-2030: two `homeSeed` inserts hit the shared dev DB and only a foreign key
stopped them). A seed with no such foreign key would commit into the shared DB, and a spec could pass or fail for the
wrong reason.

## What Changes

- **BREAKING (local e2e only)**: the e2e DB helpers take their connection from the Playwright process environment
  only (`E2E_DATABASE_URL`, else `DATABASE_URL`; `DB_USER`/`DB_PASSWORD` likewise). The `backend/.env` fallback for any
  database value is removed. With no URL set, every helper call throws a fixed message before spawning `psql`. CI
  already exports `DATABASE_URL`/`DB_USER` at job level, so no workflow change is expected.
- Every e2e `psql` call made on behalf of a test is anchored to a user the backend under test registered: before the
  caller's SQL runs, in the same `psql` session, a guard checks that this user exists in the connected database and
  aborts (nothing written, caller SQL never executed) when it does not. This catches a URL that is set but points at a
  different database from the backend's.
- The run-teardown cleanup keeps its existing exact-id-and-email all-or-nothing check (already aborts on a foreign
  database) and inherits the explicit-env rule.
- No refusal message contains a URL, user, password, or host; a selftest proves it.
- A red/green probe (committed evidence) runs the helper against a backend on the lane DB with the URL unset, pointing
  at a second throwaway DB, and matching.
- `e2e/README.md` documents how the helpers pick their database.

## Capabilities

### New Capabilities

- `e2e-seed-database-guard`: how the e2e database helpers choose their connection and refuse to act on a database
  other than the backend under test's.

### Modified Capabilities

(none — `e2e-test-user-cleanup`'s requirements are unchanged; its connection source changes through the new
capability.)

## Impact

- `e2e/support/db.cjs`, `e2e/support/userCleanupRun.cjs`, the seed helpers (`homeSeed.ts`, `historySeed.ts`,
  `insightSeed.ts`), the specs that call `psql` directly, `e2e/support/userCleanup-selftest/*`, the new selftest,
  `e2e/README.md`, `scripts/prune-orphan-conversation-folders.mjs`, and the callers outside `e2e/`:
  `helio-mcp/scripts/movePanelsSeam.ts`, `helio-mcp/scripts/layoutPreconditionSeam.ts`,
  `scripts/landing-captures/run.mjs`.
- Local developers running `npm run e2e` against the main-checkout backend must export `DATABASE_URL` (and `DB_USER`
  when the URL has no credentials).
- No product code, no backend endpoint, no migration.
