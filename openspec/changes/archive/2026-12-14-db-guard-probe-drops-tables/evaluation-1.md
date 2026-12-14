## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: dc6d01b88e78a663276fdfb5bd882e1e6456919b (commits 6d445ba44 red self-test, dc6d01b88 probe fix + README),
base 5fd3dd0da (resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (drops every table it creates, success and failure): `dbGuardProbe.mjs` records pre-existence with
  `to_regclass`, creates only missing tables, appends to `created` right after each create, and drops exactly those in
  reverse order in a `finally`. Each teardown step has its own try/catch and sets `process.exitCode = 1`; the original
  error still propagates. Matches D1/D2.
- AC2 (README): `e2e/README.md` names `e2e_guard_probe` in both databases, `users` in the other database only when
  absent, and the registered user. It says the tables are removed on success and failure, that pre-existing tables are
  kept (`e2e_guard_probe` emptied), and how to run the self-test. Matches D5.
- AC3 (no new table in either database): proven by the self-test (cases 1 and 3) and by my own `\dt` before/after, below.
- tasks.md: all items ticked and they match the diff. Scope is tight: no change to `db.cjs`, the guard or callers.
  New file is 204 lines, the probe 132 (under the ~400-line budget). `package.json` runs both self-tests.
- Spec delta `e2e-seed-database-guard` ADDED requirement matches the behavior.
- workflow-state.md `CONSTRAINTS: []`. The lane constraints file was honored in what I could observe: lane DBs only,
  no .env reads, exact-id user deletes.

### Phase 2: Code Review — PASS
Gates (my own fresh runs in WORKTREE_PATH; no `frontend/**` or `backend/**` files changed, so the frontend build, jest
and sbt gates are not triggered):
- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `check:e2e-user-cleanup`, `check:openspec`, `check:repo-integrity`, `check:no-credential-leak`,
  `check:e2e-evidence-paths`: all exit 0
- `npm run check:e2e-db-guard:selftest` with `E2E_PROBE_BACKEND_DB=helio_hel2129 E2E_PROBE_OTHER_DB=helio_hel2129_other
  BACKEND_PORT=10468` and servers started on helio_hel2129 via start-servers.sh: dbGuard.selftest 20 passed, 0 failed;
  dbGuardProbe.selftest **9 passed, 0 failed, 0 skipped**, so case 3 was executed. Exit 0.
- `\dt` (public table names) on both lane DBs, before and after the self-test: identical. helio_hel2129 has 62 backend
  tables and helio_hel2129_other has none. No `hel2049-probe-%` user remains.

My own mutations, applied in a `git worktree add --detach` copy under the lane scratch dir (removed afterwards; the
lane worktree is unchanged, `git status` clean, HEAD unchanged):
- M1, `users` never added to `created` (a partial teardown that the executor's mutations a/b/c did not cover):
  **RED**, 7 passed and 2 failed. Case 1 fails with "helio_hel2129_other gained users" and so does case 3. The
  self-test's per-case restore removed the leak.
- M2, the probe-user delete is skipped in teardown (`if (user && false)`): **stays GREEN**, 9 passed. The probe user
  leaked into helio_hel2129, and I deleted it by exact id with `buildUserDeleteSql`. This is a test-coverage gap, not a
  defect in the shipped code. See the suggestions below.

Code-quality notes: the code is readable, has no dead code, and prints only database and table names. SQL is
interpolated only from fixed table-name literals and the backend-returned UUID (pre-existing pattern), so there is no
injection surface for a hand-run tool.

### Phase 3: UI Review — N/A
No trigger paths changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). The servers were started
only to run the self-test's case 3 against a live backend.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `e2e/support/dbGuardProbe.selftest.mjs` case 3: also assert that the probe user is gone after the run. Parse the user
  id or email from the probe's stdout, or count `users` rows matching `hel2049-probe-%` before and after on
  `E2E_PROBE_BACKEND_DB`. Mutation M2 (user delete removed from teardown) currently stays green. The proposal lists the
  exact-id user delete in the `finally` as part of the change, but no test covers it. The tables ACs do not require
  it, so this does not block.
- The new "register succeeded, then a later step throws" teardown path (user deleted on failure) has no forced case.
  It could be added together with the suggestion above if it is cheap.
