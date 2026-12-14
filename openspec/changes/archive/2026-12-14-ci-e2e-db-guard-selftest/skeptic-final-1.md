## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `fe5de1ca50c1cf170cc022dcee61f1f323d26aa5` (also the head of draft PR #1496). Review base resolved
live with `resolve-review-base.sh` (exit 0): `792eedfc374f16c0d4e0d53023f97d35e6a11de1`. Net code diff:
`.github/workflows/ci.yml` (+7), `e2e/README.md`, `e2e/support/dbGuard.selftest.mjs`, `e2e/support/dbGuardProbe.mjs`,
`e2e/support/dbGuardProbe.selftest.mjs`, new `scripts/ci-e2e-db-guard-selftest.sh`, plus the change dir. No
`frontend/**` or `backend/**` changes, so the UI/design step does not apply and no servers were started.

### What I verified (with evidence)

- **Ticket text.** Read HEL-2130 and HEL-2150 from Linear; their ACs match `ticket.md`.
- **Break commits net to zero.** `git diff 4e5a07850^ 04faf7317` is empty (R1 fully reverted); R2 (`400f2c9b1`)
  replaced the teardown `DROP TABLE` with `SELECT 1;`, and `1967b5f73` restores it. `e2e/support/db.cjs` is absent
  from the net diff.
- **Runs on every PR, in a job with Postgres (HEL-2130 AC1).** The step "e2e DB guard self-tests (strict)" is in
  `e2e-prod-build` (ci.yml ~:916), which has no `if:` or `needs:`. The workflow triggers on `pull_request` to `main` with no
  paths filter. The job has a Postgres service, `DATABASE_URL=.../helio` and `BACKEND_PORT=8080`.
- **Database-backed cases executed, not skipped, at HEAD.** I pulled the raw log of job 152041217764 (run 49397805487,
  headSha fe5de1ca5, `e2e-prod-build` = success) and read the step myself:
  `ok - a user the database has: the call runs and writes`, `20 passed, 0 failed, 0 skipped`, case 0 to case 3 all
  `ok`, including the new `case 0 the probe created and dropped nothing (no 'probe table' line)`,
  `14 passed, 0 failed, 0 skipped`, `wall time: 3s (exit 0)`, `OK: both self-tests ran every case (2 summaries, 0 skipped)`.
  The throwaway database was `e2e_probe_other_49397805487_4582`.
- **Red on CI for HEL-2130 (R1).** Run 49370972185 has headSha 4e5a07850 (the R1 commit), and job 151944236511
  concluded `failure`. In the step log: `FAIL - backend/.env names a database but the helper refuses and spawns nothing: 1 spawn(s): env-file url`,
  `19 passed, 1 failed, 0 skipped`, `##[error]Process completed with exit code 1.`
- **Red on CI for HEL-2150 (R2).** Run 49382614390 has headSha 400f2c9b1 (the R2 commit), and job 151985408656 concluded
  `failure`, with 4 table-leak `FAIL -` lines, `9 passed, 4 failed, 0 skipped` and exit 1.
- **Greens between breaks.** Run 49368091114 (9b8e24cf5), 49377519149 (04faf7317, the R1 revert) and 49385328207
  (1967b5f73, the R2 revert) all show `e2e-prod-build` = success. Each overall run reads `cancelled` because a later push
  superseded it (the per-PR concurrency group). The job itself completed in each case.
- **Added runtime.** The step started at 21:37:07.21 and the next step at 21:37:11.03 in the HEAD log, about 4 s. Earlier
  greens took 3 s and 5 s. The job took 209 s at HEAD (21:34:29 to 21:37:58, from the GitHub API) against an 8 min
  timeout. The step's cost of a few seconds is inside run-to-run noise.
- **Explicit-port refusal (HEL-2150 AC2).** `dbGuardProbe.mjs:35-41` refuses when `BACKEND_PORT` is unset or empty,
  before `require(db.cjs)` and before any DB access. I ran it with no port:
  `dbGuardProbe: BACKEND_PORT is not set; export BACKEND_PORT=<port of the backend serving no_such_db_a> (there is no default)`, exit 2.
  A grep for `10388` over `e2e/`, the CI script and `package.json` finds nothing.
- **Strict mode is real (non-vacuity).** I ran these locally with no database:
  - `dbGuard.selftest.mjs` without strict mode: `16 passed, 0 failed, 1 skipped`, exit 0.
  - With `E2E_DB_GUARD_SELFTEST_STRICT=1`: `FAIL - database-backed cases: strict mode: DATABASE_URL is not exported`, exit 1.
  - The probe self-test with strict mode and no DB names: `FAIL - strict mode: ...`, exit 1. With strict unset it prints
    `SKIPPED`, exit 0. With `E2E_DB_GUARD_SELFTEST_STRICT=` (empty): exit 2.
  - The CI script also checks the output independently: any `skip` line other than the summaries fails it, and it needs
    exactly two `N passed, 0 failed, 0 skipped` summaries.
- **CI script hygiene (fe5de1ca5).** The `trap finish EXIT` is set before `mktemp`/`createdb`. `finish` drops the throwaway
  database, checks that it is gone and removes `$OUT` on every exit path. The script prints only database names and the
  port, never the URL, user or password. `bash -n` passes. shellcheck is not installed here.
- **README (HEL-2150 AC3).** `e2e/README.md:234-252` documents: the port is required, a missing port is exit 2 naming the
  variable, there is no default, `DB_USER`, case 0, strict mode, the CI step name and the script. This matches the code.
- **Format.** `prettier --check` on the touched mjs, md and yml files passes. Evaluator-1 pasted lint and
  `check:openspec` output for 0db6d9122. The later delta (fe5de1ca5) is one assertion and the trap move, and both are
  covered by the green HEAD CI run above.

### Verdict: CONFIRM

### Non-blocking notes (required at Delivery, before the PR leaves draft)

- `ci-evidence.md` is stale against HEAD. Its green log shows `13 passed` for the probe self-test, with no case-0
  "probe table" assertion. Its "final green" is 49385328207. Add run 49397805487 (job 152041217764; `14 passed, 0 failed, 0 skipped`,
  step about 4 s, job 209 s) as the head's green evidence.
- The PR #1496 body still says the evidence "will be recorded". The driver requirements need the PR itself to show the
  executed-cases step log, link both red runs (49370972185 for HEL-2130, 49382614390 for HEL-2150) and state the added
  runtime (about 3-5 s per step). Update the body at Delivery.
- The HEL-2150 AC names "the job that already runs the e2e support selftests" (`frontend`). The step runs in
  `e2e-prod-build` instead. This is disclosed in the PR body and design D1, and justified: `frontend` has no Postgres
  and no backend. In CI the "backend db" is the job's ephemeral service database, not one the script creates; only the
  "other" database is created and dropped. I accept the deviation because it is disclosed. Closing HEL-2150 with the PR
  comment remains a Delivery step.
