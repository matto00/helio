## Context

- `npm run check:e2e-db-guard:selftest` = `node e2e/support/dbGuard.selftest.mjs && node e2e/support/dbGuardProbe.selftest.mjs`
  (root `package.json`). No workflow or hook runs it (verified: `grep check:e2e-db-guard .github/ .husky/` is empty).
- `dbGuard.selftest.mjs` (313 lines, HEL-2049): spy-based cases need no database; two database-backed cases run only
  when `DATABASE_URL`/`E2E_DATABASE_URL` is exported, and its matching-user case additionally skips when the `users`
  table is empty (it reads an existing id); a migrated database always holds the V10 system user (see D3). Its
  summary is `N passed, M failed` (no skipped count).
- `dbGuardProbe.selftest.mjs` (225 lines, HEL-2129): exits 0 with `SKIPPED` when `E2E_PROBE_BACKEND_DB` /
  `E2E_PROBE_OTHER_DB` are unset; case 3 (success) skips without `BACKEND_PORT` or a healthy backend there. Its own
  `admin()` and the probe's run `psql -h localhost <db>` with no user flag, so they authenticate from libpq env
  (`PGUSER`/`PGPASSWORD`).
- `dbGuardProbe.mjs:33`: ``const BACKEND = `http://localhost:${process.env.BACKEND_PORT ?? "10388"}`;``
- CI jobs (`.github/workflows/ci.yml`, 1019 lines): `frontend` (runs the other e2e support selftests at :153-163, no
  Postgres, no backend); `e2e` (14 legs, Postgres + backend, 25 min); `e2e-prod-build` (one job, Postgres service
  user/password `helio`/`helio`, database `helio`, backend on `BACKEND_PORT=8080` started and health-waited by
  `.github/actions/e2e-setup`, measured ~196 s, `timeout-minutes: 8`, in `ci-complete`'s `needs`).
- Archived HEL-2049 (`2026-12-13-e2e-seed-db-backend-guard`) and HEL-2129 (`2026-12-14-db-guard-probe-drops-tables`)
  record why the guard and probe look as they do; nothing here changes their behaviour beyond the port refusal.

## Goals / Non-Goals

**Goals:** both self-tests run on every PR with every case executed (a skip is a failure there); a weakened guard and
a leaking probe each turn the CI step red, proven on CI; the probe has no default port; README matches.

**Non-Goals:** changing `db.cjs`; changing what the probe or its cases check; running the self-tests in a pre-commit
hook; splitting `ci.yml`.

## Decisions

### D1. Host job: `e2e-prod-build`, not `frontend`

Case 3 of the probe self-test needs a running backend serving the database, and the guard self-test's database cases
need a Flyway-migrated Postgres database (D3). `frontend` has neither; adding them means a second sbt backend
boot (minutes). The 14 `e2e` legs have both, but the step would run 14 times or need a leg condition, on the
tightest-budget job. `e2e-prod-build` already has Postgres and a healthy backend at the point `e2e-setup` returns,
runs once per PR, and has ~5 min of headroom under its 8 min limit. HEL-2150's wording ("the job that already runs the
e2e support selftests") names `frontend`; its intent is that the probe self-test runs in CI against throwaway
databases, which `frontend` cannot do. This deviation is stated in the PR. The step is placed right after
`e2e-setup` and before `Build frontend (production)`, so it never runs while the `@prod-build` latency tests measure.

### D2. Strict mode: `E2E_DB_GUARD_SELFTEST_STRICT=1`

Both self-tests read this variable once. When it is `1`, every place that would print a skip instead records a
failure with the same reason text (`FAIL - database-backed cases: DATABASE_URL is not exported`, `case 3: BACKEND_PORT
not set`, ...), and the probe self-test's top-level `SKIPPED` exit 0 becomes exit 1. Default (unset) behaviour is
unchanged, so `npm run check:e2e-db-guard:selftest` stays runnable locally without databases. Any other value than
`1` or unset (including set-but-empty) is a usage error (exit 2, naming the variable), so a typo cannot silently
disable strictness. Summary lines (skeptic-design-1 CR2, option a): `dbGuard.selftest.mjs`'s summary changes from
`N passed, M failed` to `N passed, M failed, K skipped` (a counted `skip -` line increments K in default mode); the
probe self-test's summary is already `N passed, M failed, K skipped`. The log lines that prove execution in CI are
therefore: every `  ok - ...` line of the guard self-test including the two database-backed ones and the matching-user
one, its summary `... 0 failed, 0 skipped`, every `case 0..3` verdict line of the probe self-test, and its summary
`... 0 failed, 0 skipped`.

**The probe's own `DB_USER`** (skeptic note): `dbGuardProbe.mjs` forces `DB_USER = process.env.USER` for its `db.cjs`
writes; in CI that is `runner`, a role the service does not have, so every case would print `REFUSED (authentication
failed)` and the green log would misread. It becomes `process.env.DB_USER ?? process.env.USER`, read ONCE at startup
into a constant (`runCase` writes `DB_USER` back into `process.env`), so locally (`DB_USER` the lane user or unset)
behaviour is unchanged.

**Port-10388 hazard during our own proofs** (skeptic-design-2 CR1): any run of the UNCHANGED probe without
`BACKEND_PORT` (task 1.1) or of the M3 mutation (restored default) would talk to whatever listens on 10388, possibly
another lane's backend. Before each such run the executor starts its own throwaway listener on `127.0.0.1:10388`
(a few lines of `node:http`, answering `503` to every request, started in the background with its PID recorded) and
confirms the bind succeeded; if 10388 is already in use (`EADDRINUSE`, or `ss -ltnH 'sport = :10388'` non-empty) the
step stops and parks instead of running. The listener is stopped by its exact PID right after the run, and the bind
confirmation plus the empty `ss` output before binding are recorded in `red-before.txt` / `mutations.txt`.

### D3. Matching-user case: no new code; its anchor is measured

(Revised after skeptic-design-1 CR1.) A Flyway-migrated database is never user-less: `V10__owner_id.sql` inserts the
system user `00000000-0000-0000-0000-000000000001` and no migration deletes it. So once the CI backend has run Flyway,
`SELECT id FROM users LIMIT 1` returns a row and the matching-user case runs. No register-through-backend fallback is
added. In strict mode the empty-`users` branch simply fails (D2). The red-first run (task 1.1) and the CI green log
record that the case ran (`ok - a user the database has: the call runs and writes`), so the premise is measured.

### D4. The probe requires an explicit port

`dbGuardProbe.mjs` checks `process.env.BACKEND_PORT` right after its argument checks, before `createRequire` and
before any `admin()` call: unset or empty prints
`dbGuardProbe: BACKEND_PORT is not set; export BACKEND_PORT=<port of the backend serving <backend db>> (there is no default)`
to stderr and exits 2. The `?? "10388"` default is removed. `dbGuardProbe.selftest.mjs` gains **case 0**, run first
under the same clean-start precondition: the probe child is spawned with `BACKEND_PORT` deleted from its env; verdicts
are exit non-zero, stderr contains `BACKEND_PORT`, and both databases' table lists are unchanged (the restore helper
runs as for every case). Cases 1 and 2 already pass an explicit unused port; case 3 passes the explicit one. The new
file stays under 300 lines.

### D5. CI runner script `scripts/ci-e2e-db-guard-selftest.sh`

Kept out of `ci.yml` (already over the ~400-line soft limit; a workflow file, which recent PRs have grown by a few
lines; this one adds about 8). The script (`set -euo pipefail`):

1. requires `BACKEND_PORT`, `PGUSER`, `DATABASE_URL` (fails naming a missing one, never prints a value; `PGPASSWORD`
   is optional, for trust/peer-auth lanes, and is never printed);
2. picks `E2E_PROBE_BACKEND_DB` = the database name parsed from `DATABASE_URL` (the backend's own; in CI the job's
   service database, created fresh for the job and discarded with it) and creates
   `OTHER=e2e_probe_other_${GITHUB_RUN_ID:-local}_$$` with `createdb -h localhost`;
3. installs, immediately after the `createdb`, `trap finish EXIT` where `finish()` (skeptic-design-1 CR4):
   saves `rc=$?`; runs `dropdb -h localhost --if-exists "$OTHER" || rc=1`; then runs
   `psql -h localhost -Atc "SELECT count(*) FROM pg_database WHERE datname = '$OTHER'" postgres` and, unless it prints
   `0`, prints `FAIL: throwaway database $OTHER was not dropped` and sets `rc=1`; finally `exit "$rc"`. So a failing
   self-test is never masked by a successful drop, and a leftover database fails even a green run;
4. runs `E2E_DB_GUARD_SELFTEST_STRICT=1 E2E_PROBE_BACKEND_DB=... E2E_PROBE_OTHER_DB=$OTHER npm run check:e2e-db-guard:selftest`
   as `set +e; <cmd> 2>&1 | tee "$out"; rc=${PIPESTATUS[0]}; set -e` (skeptic-design-2 CR2), `$out` a file under
   `${RUNNER_TEMP:-${TMPDIR:-/tmp}}`, so the case lines reach the step log on failure as well as on success; prints its
   wall time in seconds (`SECONDS`), so the PR can quote the added runtime from the log; when `rc` is non-zero it skips
   step 5 and exits with `rc` (through `finish()`). The command is the fixed default or `E2E_DB_GUARD_SELFTEST_CMD`,
   run as `bash -c "$cmd"`, never `eval`;
5. **outer vacuity check** (skeptic-design-1 CR3), independent of the self-tests' own strict mode: after a zero exit,
   fail (`FAIL: ...`, naming the line) if any captured line other than a summary line matching the pattern below
   matches `/skip/i` (a summary line with a non-zero skipped count is itself a failure), or if either summary line is missing:
   the guard self-test's `^\d+ passed, 0 failed, 0 skipped$` and the probe self-test's
   `^\d+ passed, 0 failed, 0 skipped$` must each appear exactly once (two matches in total); a missing second summary
   also catches the `a && b` chain being cut short or the probe self-test exiting early.

It refuses to run when `OTHER` would equal the backend database, and never targets a database it did not create
except the backend's own (which the probe self-test already protects with its clean-start precondition and per-case
restore). Only database names and counts are printed.

### D6. The CI step

In `e2e-prod-build`, after `- uses: ./.github/actions/e2e-setup`:

```yaml
      # HEL-2130/HEL-2150: the e2e DB guard + probe self-tests, strict (a skipped case fails), on the job's own
      # backend and database plus a throwaway database the script creates and drops.
      - name: e2e DB guard self-tests (strict)
        env:
          PGUSER: helio
          PGPASSWORD: helio
        run: scripts/ci-e2e-db-guard-selftest.sh
```

`DATABASE_URL`, `DB_USER`, `DB_PASSWORD` and `BACKEND_PORT` come from the job env already. `psql`/`createdb`/`dropdb`
are on the `ubuntu-24.04` image (verified on the first CI run: the step log shows the client version; if absent the
script fails naming the missing binary, it never skips).

### D7. Proof

- Local (lane DB + lane backend): red first. Before implementation, run the strict command against the unchanged
  self-tests to show they report skips/pass vacuously where strict mode is needed, and that the unchanged probe runs
  without `BACKEND_PORT`; commit the raw output as `.txt` in the change dir.
- Local mutations, each a separate run of `scripts/ci-e2e-db-guard-selftest.sh` (or of the named self-test) with raw
  output kept; for every red mutation the output must contain the failing case's `FAIL -` (or verdict) line, showing
  the script echoes case lines on failure: (M1) restore the `backend/.env` fallback in a scratch
  copy of `db.cjs` via `HEL2049_DB_PATH` -> guard self-test red; (M2) remove the probe teardown's `DROP TABLE` ->
  probe self-test red; (M3) remove the D4 refusal check and restore the original `?? "10388"` line -> case 0 red (via its
  stderr-names-`BACKEND_PORT` verdict; the probe hits the executor's 503 listener on 10388); (M4) strict mode with `BACKEND_PORT` unset -> the
  probe self-test red, naming the missing variable, and strict mode with `DATABASE_URL` unset -> the guard self-test
  red; (M5) remove the `dropdb` line from `finish()` -> the script fails naming the leftover database (then drop it by
  exact name by hand); (M6) edit a scratch copy of a self-test to print a `skip -` line without failing, or remove the
  strict check from one skip site -> the script's outer vacuity check fails on its own; (M7) `E2E_DB_GUARD_SELFTEST_STRICT=`
  (empty) and `=yes` -> exit 2 naming the variable. For M6 the script takes an override of the command it runs
  (`E2E_DB_GUARD_SELFTEST_CMD`, default `npm run check:e2e-db-guard:selftest`) so a scratch copy can be pointed at
  without editing tracked files.
- CI: the branch is pushed and a **draft** PR opened during Execution so CI runs. Evidence required: one green run's
  `e2e DB guard self-tests (strict)` log showing every case `ok`/verdict lines executed and `0 skipped`, plus the
  step's runtime; then two separate pushes of deliberate breaks, each waited to completion of `e2e-prod-build` before
  the next push (a new push cancels the PR's in-flight run): (R1, HEL-2130) restore the `backend/.env` fallback in
  `e2e/support/db.cjs` -> the step fails; revert; (R2, HEL-2150) remove a probe table drop in
  `e2e/support/dbGuardProbe.mjs` -> the step fails; revert. Each break is its own commit and its revert its own commit;
  run URLs recorded in `ci-evidence.md`. R1 and R2 cannot share one push: the npm script is `a && b`, so a failing
  guard self-test stops the probe self-test from running.

## Risks / Trade-offs

- The backend database in CI is the job's service database, not one the step creates: a backend serving a step-created
  database would need a second backend boot. The probe self-test's clean-start check and per-case restore already
  leave it as found, and the whole service is discarded with the job.
- The probe self-test's case 3 registers a user in `e2e-prod-build` before the `@prod-build` tests: it is deleted by
  exact id before the step ends (and the self-test fails if one is left); the prod-build specs register their own users.
- The draft PR opened during Execution IS the delivery PR: it is marked ready at Delivery after the squash
  (force-pushed with `--force-with-lease`); the break and revert commits disappear in the squash. The host-job
  deviation (D1) is stated in the PR body and in HEL-2150's closing comment.
- Red-proof pushes trigger full CI runs (cost accepted by the driver's requirement).

## Planner Notes

- Self-approved: host job `e2e-prod-build` (D1) with the HEL-2150 wording deviation stated in the PR; variable name
  `E2E_DB_GUARD_SELFTEST_STRICT`; draft PR opened during Execution so the CI red proofs exist before the final gate.
