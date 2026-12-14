## Context

`e2e/support/dbGuardProbe.mjs` (88 lines, HEL-2049) runs `CREATE TABLE IF NOT EXISTS e2e_guard_probe` on the backend
("lane") database and `CREATE TABLE IF NOT EXISTS users (id uuid PRIMARY KEY); CREATE TABLE IF NOT EXISTS
e2e_guard_probe` on the other database through its own `admin(db, sql)` psql helper, registers a user through the
backend, runs three cases, and deletes the user by exact id only on the success path. Nothing is ever dropped, and any
throw (register non-201, connection refused) skips the user delete too. `users` is created in the other database
because the guarded `db.cjs` anchor check selects from `users`; without it case 2 would error for the wrong reason.

`e2e/support/dbGuard.selftest.mjs` (313 lines) is the existing self-test, run by `npm run
check:e2e-db-guard:selftest`; its database-backed cases run only when `DATABASE_URL` is exported. It is not in CI.

## Goals / Non-Goals

**Goals:** the probe drops what it created on every exit path; never drops what it did not create; README documents
it; a failable self-test proves it. **Non-Goals:** see proposal.md.

## Decisions

### D1. Record pre-existence, drop only what this run created

Before creating anything the probe asks each database `SELECT to_regclass('public.<t>') IS NOT NULL` for each table it
would create (`e2e_guard_probe` in both, `users` in the other). It creates each missing table with a plain `CREATE
TABLE` (no `IF NOT EXISTS`), one statement per table, and pushes `{db, table}` onto a `created` list immediately after
that create succeeds. Teardown runs `DROP TABLE IF EXISTS <table>` for exactly the `created` entries, in reverse order.
A pre-existing `e2e_guard_probe` (a leftover of the old probe) is reused and truncated as today, and is not dropped;
a pre-existing `users` is never touched beyond the reads the cases already do. Alternative rejected: unconditional
`DROP TABLE IF EXISTS users` in the other database would destroy a real `users` table if the probe is ever pointed at
a real database, the exact harm the ticket describes.

### D2. One `try/finally` around everything after the first create

Everything from the first create to the last case sits inside `try { ... } finally { teardown() }`. Teardown, in
order: delete the probe user by exact id with `buildUserDeleteSql` when registration returned a user (lane database);
then drop the `created` tables. Each teardown step runs in its own try/catch so one failing step does not skip the
rest; teardown failures are printed (database and table names only, never a URL) and force a non-zero exit, and they
never replace the original error, which is rethrown. A top-level failure exits non-zero.

### D3. Make the failure path forceable without editing the probe

The failure the self-test forces is a register call to a port with nothing listening (`BACKEND_PORT` set to an unused
port): `fetch` rejects after the tables were created. The unused port is chosen by the self-test: it binds a
`node:net` server to port 0 on localhost, reads the assigned port, closes the server, then passes that port as
`BACKEND_PORT` to the probe child. No test-only hook is added to the probe.

### D4. Proof lives in a new `e2e/support/dbGuardProbe.selftest.mjs`, run by the existing npm script

Adding the cases to `dbGuard.selftest.mjs` (313 lines) risks crossing the ~400-line limit, so a new file holds them
and `check:e2e-db-guard:selftest` runs both files (`node a && node b`). The new self-test runs the probe as a child
process (`node e2e/support/dbGuardProbe.mjs e2e/support/db.cjs new <lane> <other>`) and lists `SELECT tablename FROM
pg_tables WHERE schemaname = 'public' ORDER BY 1` on both databases before and after.

Configuration and refusals (each a non-zero exit with a message naming the database and table, never a skip):
- the databases come from `E2E_PROBE_BACKEND_DB` and `E2E_PROBE_OTHER_DB`; when either is unset the file prints
  `SKIPPED: E2E_PROBE_BACKEND_DB / E2E_PROBE_OTHER_DB not set` and exits 0, so the npm script stays runnable without
  databases;
- it refuses when the two names are equal;
- **clean-start precondition, checked before every case:** `e2e_guard_probe` must be absent from both databases and
  `users` absent from the other database (apart from the `users` case 2 itself creates, checked before it creates it).
  A leftover fails the run naming the table and database. Without this, a leftover from an earlier run (the red run
  included) makes the fixed probe treat its tables as pre-existing, drop nothing, and pass every comparison vacuously.
- **per-case restore:** once a case's after-listing and verdict are recorded, the self-test drops, by exact name, only
  the tables in {`e2e_guard_probe` in both databases, `users` in the other database} that were absent in that case's
  before-listing and present after it (safe: the precondition proved them absent), printing
  `case N: removed leaked <table> from <db>` for each. This never changes the case's verdict, so a red run (the
  unchanged probe, or a mutation) still executes every later case from a clean start.

Cases:
1. **forced failure** (D3 port): probe exits non-zero; both table lists equal their before lists.
2. **pre-existing `users`** (D3 port, so the failure path): the self-test checks `to_regclass('public.users')` in the
   other database is null, runs a plain `CREATE TABLE users (id uuid PRIMARY KEY)` there and inserts one row (case
   2's before-listing, the one the per-case restore compares against, is taken after this setup create); after
   the probe, `users` still exists with exactly that row and `e2e_guard_probe` is gone from both databases. The
   self-test then drops the `users` table it created (only it) with `DROP TABLE IF EXISTS` in a `finally`, so a
   mutation that already dropped it reports a clean red instead of a teardown error.
3. **success**: uses no default port. It runs only when `BACKEND_PORT` is explicitly set in the self-test's
   environment (else it prints `case 3 SKIPPED (BACKEND_PORT not set)`) and a backend answers `GET /health` there
   (else `case 3 SKIPPED (no backend on BACKEND_PORT)`); the explicit port is passed to the probe child. The probe's
   own `10388` default is unchanged (out of scope);
   probe exits 0; both lists equal their before lists; the probe's own output line must show the registered user
   present in `E2E_PROBE_BACKEND_DB` (count 1), else the case fails naming the database (a backend serving another
   database would make the exact-id delete miss). When no backend answers it prints
   `case 3 SKIPPED (no backend on BACKEND_PORT)`, and the summary line counts it as skipped.
   Case 3 also compares the count of `hel2049-probe-` users in `E2E_PROBE_BACKEND_DB` before and after and fails if one
   is left (deleting any leak by exact id), so a teardown that skips the user delete is red (mutation M2).

Only database and table names (and counts) are printed. Mutations and the cases expected, at least, to catch each
(an extra red case is fine; a listed case staying green is not): (a) remove the
drops from teardown -> cases 1 and 3; (b) drop tables regardless of pre-existence -> case 2; (c) teardown on the
success path only -> case 1.

### D5. README

The `dbGuardProbe.mjs` paragraph in `e2e/README.md` names what is created in each database (`e2e_guard_probe` in both,
`users` in the other only when absent, one registered user on the backend database), says they are removed on success
and failure, that the self-test's success case runs only with `BACKEND_PORT` exported to the backend serving
`E2E_PROBE_BACKEND_DB`, that pre-existing tables are kept (a pre-existing `e2e_guard_probe` is emptied, not dropped), and how to run the probe self-test with its two variables.

## Risks / Trade-offs

- A process killed with SIGKILL still leaks; `finally` covers throws and normal exit only. Acceptable for a manual tool.
- Case 3 needs a running backend, so a run without one proves the failure path only; the evidence run must include
  case 3 (servers on the lane database).

## Planner Notes

- Self-approved: new self-test file instead of growing `dbGuard.selftest.mjs`; env-var names `E2E_PROBE_BACKEND_DB` /
  `E2E_PROBE_OTHER_DB`; leftover tables from old probe runs are not cleaned up (non-goal).
