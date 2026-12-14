## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD `1a3c8c17a7e2afb688ab14fd26fc130dacbc959e` (worktree; the planning artifacts are untracked). `origin/main` has moved
one commit ahead (8480421cd). That commit touches only `e2e/support/hel2040-markdown.ts`, and nothing under `.github`,
`e2e/support/db*`, `e2e/README.md`, `package.json` or `scripts`, so there is no planning conflict.

### What I verified (with evidence)

**Change requests from skeptic-design-2**

- **CR1 (the port-10388 hazard in our own proofs) is addressed.** D2 now has a "Port-10388 hazard" paragraph:
  - the executor binds its own 503 listener on `127.0.0.1:10388` and confirms the bind;
  - it parks if the port is already in use (checked with `ss` or `EADDRINUSE`);
  - it stops the listener by exact PID;
  - it records the empty `ss` output in `red-before.txt` and `mutations.txt`.
  
  Task 1.1 cites this paragraph and applies the same guard to M3 in 5.2. The hazard is real. `dbGuardProbe.mjs:33` is
  ``const BACKEND = `http://localhost:${process.env.BACKEND_PORT ?? "10388"}`;``, and the probe registers a user at
  `:73-84`, which teardown deletes only from LANE (`:114-117`).
- **CR2 (echoing output on failure) is addressed.**
  - D5 step 4 now runs `set +e; <cmd> 2>&1 | tee "$out"; rc=${PIPESTATUS[0]}; set -e`.
  - The vacuity check (step 5) runs only when rc is 0. A non-zero rc exits through `finish()`.
  - D7 requires every red mutation's output to contain the failing case's `FAIL -` or verdict line.
  - `FAIL -` lines go to stderr (`dbGuard.selftest.mjs:31`, `dbGuardProbe.selftest.mjs` `verdict`), so the `2>&1` matters, and it is specified.
- **The round-2 non-blocking notes are all absorbed:**
  - D1's wording is fixed: the guard's database cases need only a migrated DB.
  - The task 3 heading is now "Strict mode and summaries".
  - `DB_USER` is read once at startup. This is needed because `runCase` writes `DB_USER` back into the environment at `dbGuardProbe.mjs:96`.
  - `dropdb … || rc=1` is in place.
  - The command runs as `bash -c "$cmd"`, never `eval`.

**Fresh review against the code and HEL-2150 (read via Linear)**

- **D3 premise (the matching-user case runs on a migrated DB) holds.**
  - `V10__owner_id.sql:2` inserts into `users`.
  - The only migrations that mention `DELETE FROM users` (V119, V128) mention it in comments only.
  - The skip site is `dbGuard.selftest.mjs:304`, and task 1.1 measures the anchor.
- **The skip sites strict mode must cover match the code:**
  - `dbGuard.selftest.mjs:255` (no URL) and `:304` (empty users);
  - `dbGuardProbe.selftest.mjs:26-27` (top-level SKIPPED, exit 0), `:193-197` (case 3 no port / unhealthy).
  
  The current guard summary at `:312` is `N passed, M failed`. D2 option (a) changes it to add `K skipped`, and states this.
- **The outer vacuity regex (D5 step 5) is sound against the current output.** The only `skip` occurrences are the skip
  lines and the summaries, and the summaries are exempt by exact pattern. Both summaries share one pattern and the
  script requires exactly two matches, so a short-circuited `a && b` chain is caught.
- **R1 (restore the `backend/.env` fallback) goes red on CI even though `backend/.env` is gitignored.**
  `check-ignore` confirms the file is ignored, so it is absent on the runner. That does not matter, because
  `dbGuard.selftest.mjs:100-125` copies `db.cjs` into a mkdtemp tree beside a fixture `backend/.env`. The test does
  not depend on a real file.
- **The CI host job facts hold** (`ci.yml:860+`):
  - `e2e-prod-build` runs on `ubuntu-24.04` with Postgres service `helio`/`helio`/`helio`.
  - The job env has `DATABASE_URL=jdbc:postgresql://localhost:5432/helio`, `DB_USER`/`DB_PASSWORD=helio` and `BACKEND_PORT=8080`.
  - `timeout-minutes: 8`, with the "measured 196 s" comment.
  - `e2e-setup` runs root `npm ci` (`action.yml:83`) and `scripts/e2e-backend.sh wait` (`:142`) before returning.
  
  So the step placement in D6 (after `e2e-setup`, before `Build frontend (production)`) has a healthy backend and node_modules.
- **The connection path works in CI.** `db.cjs:47-53,68-73` maps `DB_USER`/`DB_PASSWORD` to `PGUSER`/`PGPASSWORD`.
  The probe and self-test `admin()` use libpq env, which D6 supplies (`PGUSER`/`PGPASSWORD=helio`).
- **Nothing runs the self-tests in CI today.** `grep check:e2e-db-guard .github .husky` is empty, and
  `package.json:61` holds the `a && b` script, as the design says.
- **Coverage of the ACs:**

  | Acceptance criterion | Covered by |
  |---|---|
  | HEL-2130 CI on every PR with Postgres | D6 |
  | HEL-2130 deliberate break goes red | R1 |
  | HEL-2130 runtime stated | D5 `SECONDS` + 6.1 |
  | HEL-2150 probe self-test in CI with throwaway DB | D5 / D6 |
  | HEL-2150 break goes red | R2 |
  | HEL-2150 explicit port, no default | D4 + case 0 |
  | HEL-2150 README | 4.3 |
  | Driver: skip = fail | strict mode plus the outer check |
  | Driver: red per ticket on CI | R1 / R2 as separate pushes, each waited to completion |
  | Driver: runtime | 6.1 |

- **The HEL-2150 host-job deviation (`frontend` → `e2e-prod-build`, D1) is justified and disclosed.** `frontend` has
  no Postgres and no backend (`ci.yml:153-163`), so case 3 cannot run there. Self-approving this is within planner
  scope, because the AC's intent ("against throwaway databases") is unreachable in the named job.

### Verdict: CONFIRM

### Non-blocking notes

- **M3 as worded may not go red.** D7 M3 says "restore `?? "10388"` -> case 0 red". If the D4 refusal check stays in
  place, restoring the default is dead code and case 0 stays green. M3 should be "remove the D4 refusal check and
  restore the original line `:33`". Case 0 then goes red through its stderr-names-`BACKEND_PORT` verdict: the probe
  hits the executor's 503 listener and fails with `register failed: 503`. Keep the 10388 listener guard for it.
- **HEL-2150 says "throwaway databases it creates and drops" (plural).** In CI the backend database is the job's
  service DB, not one the step creates (see Risks). Name this in the PR body and in HEL-2150's closing comment
  alongside the D1 host-job deviation.
- **D5 step 1 requires `PGPASSWORD`.** A lane run with trust or peer auth (task 5.1, `PGUSER=$USER`) may have no
  password exported, so set a dummy value or relax the check to `PGUSER` plus `DATABASE_URL`. Either way, never print
  the value.
- **The two summaries share one pattern, so the "exactly two matches" check cannot tell which self-test printed which.**
  This is acceptable: each self-test prints its summary once, at its end. A distinguishing prefix would make the check
  stricter at no cost if the executor is editing both summaries anyway.
