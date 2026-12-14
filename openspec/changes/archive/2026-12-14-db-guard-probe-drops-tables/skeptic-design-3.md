## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` returned `READY ... branch=task/db-guard-probe-cleanup/HEL-2129`. HEAD is
  5fd3dd0da6968b4cbeae8f805b602d5d5e2b6b31. The only untracked path is the change dir, and no code has changed.
- Probe ground truth (`e2e/support/dbGuardProbe.mjs`, 88 lines):
  - Lines 45-47 create `e2e_guard_probe` in LANE, and `users` plus `e2e_guard_probe` in OTHER, all `IF NOT EXISTS`.
  - Nothing is ever dropped.
  - The exact-id user delete (line 87) runs only on success. A non-201 at line 58, or a `fetch` rejection, skips it.
  - Line 33 sets the backend to `BACKEND_PORT ?? "10388"`.
  - `admin()` (39-44) names its database explicitly, so `finally` teardown through it reaches the right databases.
  - The design's Context section is accurate.
- `e2e/support/db.cjs` (lines 4-5, 68-69) reads the URL only from the process environment. With `new` and the URL
  unset, the probe refuses, so the self-test's child never reaches a `.env`. `dbGuard.selftest.mjs` is 313 lines, so
  putting the new cases in a separate file (D4) is justified.
- `package.json:61` is a single-file script. Nothing in `.github/` or `.husky/` references it, so the `&&` chain plus
  the SKIPPED-exit-0 behaviour without databases is safe.
- `e2e/README.md:232-234`: the probe paragraph does not mention any created tables, so the AC2 gap is real.
- Spec delta: it ADDs a fourth requirement to `openspec/specs/e2e-seed-database-guard/spec.md` (which has 3 today) and
  is well-formed. Its scenarios match AC1/AC3 and the pre-existing-table guarantee.
- Round-2 CR1 is addressed. D4 now uses option (i), a per-case restore that never changes a case's verdict, and case
  2's `finally` uses `DROP TABLE IF EXISTS`. Tasks 1.1/2.2 are worded to match. Both round-2 notes were taken: the
  case-3 count check and the "at least" mutation mapping.
- Mutation mapping, traced by hand against D1/D2/D4:
  - (a) no drops: cases 1 and 3 go red, and case 2 also goes red because of the leaked `e2e_guard_probe`.
  - (b) drop regardless of pre-existence: case 2 goes red because `users` is gone.
  - (c) teardown on success only: case 1 goes red.
  - Mutation (b) never drops the lane's `users`, because the probe's table list never includes it.
- AC coverage: AC1 is covered by D1/D2 and tasks 2.1/2.2, AC2 by D5 and task 3.1, AC3 by D4 and task 2.3. There is no
  TODO/TBD, no contract impact, and no scope drift.
- The lane's ports, from `workflow-state.md:11-12`, are `DEV_PORT: 7561` and `BACKEND_PORT: 10468`. Neither is the
  probe's default `10388`, which is HEL-2049's lane port.

### Verdict: REFUTE

The probe fix (D1/D2) and the proof structure are sound. One safety gap remains in how case 3 picks its backend, and it
conflicts with binding lane constraint C14.

### Change Requests
1. **Case 3 inherits the probe's `10388` default backend port, and nothing in D4 or the tasks sets it to this lane's
   backend.**
   - **Where the default comes from.** D4 case 3 says it "runs only when a backend answers `GET /health` on
     `BACKEND_PORT` (default `10388` as in the probe)". Tasks 1.1, 2.1, 2.2 and 2.3 require case 3 to be executed, but
     never say which port.
   - **Why that is unsafe.** This lane's backend is on 10468. A self-test run without an exported `BACKEND_PORT` probes
     10388. If another lane's or the main checkout's backend is listening there, its database is one this lane must
     never touch (C14: never point anything at `helio`).
   - **What happens then.** `/health` answers, and the probe registers a real user through that backend into that
     database. The probe's exact-id delete targets `E2E_PROBE_BACKEND_DB`, so it misses, and the user leaks into a
     foreign or shared database. The case-3 count check added in round 2 only detects this after the write has
     happened.

   **Required:**
   - In D4, case 3 uses no default port. It runs only when `BACKEND_PORT` is explicitly set. When it is unset, it
     prints `case 3 SKIPPED (BACKEND_PORT not set)` and the run counts it as skipped.
   - The README text (D5) says the same.
   - Tasks 1.1, 2.1, 2.2 and 2.3 export `BACKEND_PORT=10468` (this lane's backend, `workflow-state.md`) in the same
     command as `DATABASE_URL`/`DB_USER` for every self-test or probe run that executes case 3 or a successful probe.
   - The probe's own `10388` default may stay as it is, because changing it is out of scope.

### Non-blocking notes
- D4 case 2 does not say whether its "before-listing" (the one the per-case restore compares against) is taken before
  or after the self-test creates its own `users`. If it is taken before, the restore removes `users` and prints a
  misleading `removed leaked users` line. That is harmless because the `finally` uses `IF EXISTS`. Stating "taken after
  the setup create" removes the ambiguity.
- No case checks that the probe user is deleted when a run fails after registration succeeded. D2 specifies the delete,
  but no mutation would catch its removal. The ACs do not require this, so it is not blocking.
- The tasks create `helio_hel2129` and `helio_hel2129_other` but never drop them at the end. HEL-2049's task 4.2 removed
  its other database. Consider adding a final task that runs `dropdb helio_hel2129_other`, and drops `helio_hel2129`
  too once its servers are stopped.
