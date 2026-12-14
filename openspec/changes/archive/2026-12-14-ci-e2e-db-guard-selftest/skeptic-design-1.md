## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 1a3c8c17a7e2afb688ab14fd26fc130dacbc959e (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Ticket scope.** I read HEL-2150 from Linear. Its three ACs match ticket.md. The AC wording is "the job that already runs the e2e support selftests". It does not name the `frontend` job; that job is only the one the wording points to.
- **No CI wiring today.** `package.json:61` holds `check:e2e-db-guard:selftest`. The only hits for `selftest` in ci.yml are the other `check:*` scripts. The `frontend` job (`ci.yml:21-207`) has no `services:` block and starts no backend.
- **Host job (D1) holds up.**
  - `e2e-prod-build` (`ci.yml:860-963`) has the postgres service (helio/helio/helio) and `BACKEND_PORT: 8080`. It uses `.github/actions/e2e-setup`, which includes "Wait for backend health". Its limit is `timeout-minutes: 8` against a measured 196 s.
  - It is listed in `ci-complete.needs` (`ci.yml:992`).
  - CI triggers on `pull_request` to main.
  - Probe case 3 needs a healthy backend (`dbGuardProbe.selftest.mjs:181-196`), so strict mode cannot pass in `frontend`. The deviation from the AC wording is justified by the intent and is disclosed. I accept it.
  - No structural guard scans this job's steps: `check-precommit-ci-parity.mjs` covers hook scripts only, and `check-e2e-prod-build-projects.mjs` has no ci.yml step logic.
- **Backend DB is the service DB.** It is created fresh for the job and thrown away with it. The probe self-test's `requireCleanStart` and `restoreLeaks` protect it. Booting a second backend to serve a database the step creates would cost minutes and gain nothing. I accept this.
- **R1 is catchable without a database.** The case "backend/.env present but ignored" (`dbGuard.selftest.mjs:100-125`) copies `db.cjs` beside a fixture `backend/.env` and uses the spy. A restored fallback therefore turns the step red in CI, where no real `backend/.env` exists.
- **R2 is catchable.** Probe cases 1 and 3 diff the table sets before and after (`dbGuardProbe.selftest.mjs:131-140` and `:212-216`).
- **R1 and R2 need separate pushes.** The npm script is `a && b`, as D7 says. `concurrency.cancel-in-progress` is true for PRs (`ci.yml:16-18`), so the wait-to-completion ordering in D7 is required, and it is planned.
- **D3's premise is false (see CR1).**
  - `V10__owner_id.sql:2-4` inserts the system user `00000000-0000-0000-0000-000000000001`. No migration deletes it: the only `DELETE FROM users` hits in migrations are comments in V119 and V128.
  - Live check, read-only: `SELECT count(*) FROM users WHERE id='…0001'` returns `1` in both `helio_hel2125` and `helio_hel2040`, two Flyway-migrated lane DBs.
  - So the `users` table is never empty on a migrated database. In CI the matching-user case anchors on the system user and runs, and D3's register path never runs.
- **Skip sites in the current code.** Only two exist: `dbGuard.selftest.mjs:255` and `:304` (`  skip - …`). The probe self-test has the top-level `SKIPPED` at `:24-27` and the case 3 skips at `:189-195`. Its summary at `:224` carries a skipped count. The guard self-test's summary at `:312` does not.
- **Credentials in CI.** `db.cjs` takes `DB_USER`/`DB_PASSWORD` from the job env (helio/helio), so the guard's database cases connect. The probe's own `admin()` and the self-test use libpq env, which the D6 step's `PGUSER`/`PGPASSWORD` supply. See the note below on the probe's `DB_USER=$USER`.

### Verdict: REFUTE

### Change Requests

1. **Remove D3 and task 3.2, or prove its premise with a measurement.** The design says a fresh database has an empty `users` table, so the matching-user case "needs a running backend". That is false: V10 seeds the system user on every migrated database, including the CI service DB once the backend has run Flyway. As planned, D3 adds code that registers and deletes users, carries the `e2e-user-cleanup: reviewed` marker, and may force a helper-module split. That code would never run in CI or in any lane, and no D7 mutation covers it.
   - Recommended fix: drop D3. In strict mode the empty-`users` branch then simply fails.
   - Required either way: the red-first run (task 1.1) records which anchor the matching-user case used, so the premise is measured, not assumed.
   - Update the proposal ("What Changes" bullet 2), D3, task 3.2, the spec scenario ("…or an empty `users` table with no backend to register through") and the Context line to match.

2. **D2 contradicts the code: there is no "unchanged shape" `0 skipped` summary in `dbGuard.selftest.mjs`.** Its summary is `N passed, M failed` (`:312`). Pick one option and state it:
   - (a) add a skipped count to that summary, accepting the shape change; or
   - (b) keep the shape and drop the claim.
   
   The driver requirement says "the PR shows the CI step's log with the cases executed, not skipped", so the design must name the exact log lines that prove it for each self-test.

3. **Add an outer, independent check against vacuous passes in `scripts/ci-e2e-db-guard-selftest.sh`.** Strict mode lives inside the code it is meant to police. A skip path added later that forgets the strict check, or a broken strict parse, would still turn CI green while skipping. The script should:
   - capture the self-tests' combined output;
   - fail if any line matches a skip marker (case-insensitive `skip`/`SKIPPED`);
   - fail unless the probe self-test's summary line was printed. This also catches the `a && b` chain being cut short.
   
   Add a local mutation that proves this check is red on its own, for example a self-test edited to print a skip line without failing.

4. **Resolve the two readings of D5 step 5 and M5.** As written, "after the trap fires, verifies … the throwaway database is gone" has the check after the EXIT trap, which can only happen inside the trap. M5 says "script's trap removed → the post-check fails". If the post-check lives in the trap, removing the trap removes the check too, and M5 proves nothing. Specify:
   - the structure, for example an EXIT trap function that saves `$?`, runs `dropdb`, runs the `pg_database` count check, and exits non-zero if either the self-tests or the check failed, so a failure is never masked by a successful drop;
   - M5 as "remove the `dropdb` line from the trap function → the step fails naming the leftover database".

### Non-blocking notes

- **Empty strict value.** D2 says "any other value than `1` or unset" is a usage error. Task 3.1 says "any other non-empty value". Decide how `E2E_DB_GUARD_SELFTEST_STRICT=` (empty) behaves. Treating it as a usage error is safer.
- **The probe's own case outcomes are misleading in CI.** `dbGuardProbe.mjs:85` forces `DB_USER = process.env.USER`, which is `runner` in CI, a role the service does not have. Its `db.cjs` writes will print `REFUSED (… authentication failed …)` for every case, including case 3 against the backend's own DB. The self-test asserts none of those outcomes, so nothing passes vacuously. Still, the green CI log will look like the guard refused the lane DB. Either mention this in the PR or, if in scope, use `process.env.DB_USER ?? process.env.USER`.
- **The draft PR is the delivery PR.** State in tasks 6.x that the draft PR opened during Execution is the one that ships both tickets and is marked ready at delivery. The break and revert commits disappear in the squash.
- **HEL-2150 closing comment.** Mention the host-job deviation there as well as in the PR body.
