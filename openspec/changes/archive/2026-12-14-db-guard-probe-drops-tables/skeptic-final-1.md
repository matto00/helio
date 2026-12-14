## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 70a33068495a5632363912a3422fcadda82b7101. The base was resolved live with resolve-review-base.sh: c1a24d060.
Code diff: e2e/support/dbGuardProbe.mjs, the new e2e/support/dbGuardProbe.selftest.mjs, e2e/README.md and package.json.

### What I verified (with evidence)

- **AC1: the probe drops every table it creates, on success and on failure.** In dbGuardProbe.mjs, `createTable`
  checks `to_regclass` first and adds a table to `created` only after its CREATE succeeds. All of the work runs
  inside `try`. The `finally` block deletes the probe user by exact id (`buildUserDeleteSql`) and drops each table in
  `created`, in reverse order. Each teardown step has its own try/catch: a failure sets exitCode 1 and does not hide
  the original error. I confirmed this live:
  - Success run (BACKEND_PORT=10468) exited 0. Its log shows all four cases unchanged: case 1 refused, case 2
    refused, case 3 wrote into helio_hel2129. It then printed "probe user deleted…" and three "probe table … dropped"
    lines.
  - Failure run (BACKEND_PORT=1) printed the three drop lines and exited 1 with the original fetch error.
- **AC2: the README.** e2e/README.md (the lines after line 233) names everything the probe creates:
  - `e2e_guard_probe` in both databases;
  - `users` in the other database, only when that database has none;
  - one registered user in the backend database.

  It says the probe removes all of these on success and on failure, and that pre-existing tables are kept. That
  matches the code.
- **AC3: no new table in either database.** I saved the public table names of both lane databases before any run:
  62 tables in helio_hel2129 and 0 in helio_hel2129_other. After every run I diffed against that list: the self-test,
  a direct success run, a direct failure run and three mutation runs. Both lists were identical every time. No
  `hel2049-probe-%` users were left behind (count 0).
- **Self-test, with case 3 executed.** Servers were started with start-servers.sh on helio_hel2129, and
  assert-phase reported PASS. `npm run check:e2e-db-guard:selftest` with the lane variables gave:
  - dbGuard: 20 passed;
  - probe self-test: 10 passed, 0 failed, 0 skipped, so case 3 ran;
  - exit 0.
- **My own mutations.** I ran these in a `git worktree add --detach` copy, which I removed afterwards. Each one
  turned the self-test red, and the self-test's leak restore put both databases back:
  - MA: teardown runs only on success (`finally` replaced by catch-rethrow plus an unconditional block). Red,
    3 failures: case 1 gained `e2e_guard_probe` in both databases and `users` in the other one; case 2 failed too.
  - MB: a pre-existing table is treated as created, so a pre-existing `users` gets dropped. Red, 2 failures:
    "case 2 pre-existing users survives" and "case 2 table sets unchanged: other lost users".
  - MC: `users` is never dropped from the other database. Red, 2 failures: case 1 and case 3 both report
    "other gained users".
- **Gates.** `prettier --check` passed on all 4 changed files, and `npm run lint` exited 0. Both files are well under
  400 lines (132 and 225).
- **Hygiene.** The lane worktree is as I found it, at the same HEAD. The only untracked files are the evaluator's
  evaluation-1/2.md. Servers were stopped with stop-servers.sh and both ports are closed. I never touched the shared
  `helio` database.

### Verdict: CONFIRM

### Non-blocking notes

- If the probe is killed by a signal (SIGINT or SIGKILL), `finally` does not run and the tables stay behind. That is
  outside the ticket's "on success and on failure" wording, which covers thrown failures. The next self-test run's
  `requireCleanStart` reports any leftover table loudly.
- The self-test cannot tell whether it has been pointed at a shared database, and it would create and drop tables
  there. The README limits it to throwaway lane databases, and `requireCleanStart` refuses to run when a `users`
  table already exists in the other database.
- `check:e2e-db-guard:selftest` is not called from CI or from a hook, so the probe self-test runs only when someone
  runs it by hand with the two database names set. Without them it reports SKIPPED.
