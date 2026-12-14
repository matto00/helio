## Skeptic Report — design gate (round 4, skeptic-design-4.md)

### What I verified (with evidence)
- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=task/db-guard-probe-cleanup/HEL-2129`. HEAD is `5fd3dd0da6968b4cbeae8f805b602d5d5e2b6b31` (main tip; the change dir is untracked, so no code has been written yet, as expected).
- **Ground-truth probe (`e2e/support/dbGuardProbe.mjs`, 88 lines):** line 46 creates `e2e_guard_probe` in the backend database. Line 47 creates `users` and `e2e_guard_probe` in the other database. Nothing is ever dropped. The user delete at line 87 runs on the success path only, and a non-201 response throws at line 58 before it. The proposal and D1 describe this correctly. The ticket text leaves out `e2e_guard_probe` in the other database; the artifacts cover it.
- **Unverified claims, now checked:**
  - `check:e2e-db-guard:selftest` is `node e2e/support/dbGuard.selftest.mjs` (package.json:61).
  - That script is not in `.github/` or `.husky/pre-commit` (grep returned no hits), so "not in CI" holds.
  - `dbGuard.selftest.mjs` is 313 lines, so putting the new cases in a new file (D4) is justified under the ~400-line rule.
  - Capability `e2e-seed-database-guard` exists in `openspec/specs/`, and its three requirement names do not collide with the ADDED one.
- **Each AC traced to a task:**
  - AC1 (drops on success and on failure): D1/D2, task 2.1. Proven by cases 1 and 3 and mutations (a) and (c).
  - AC2 (README): D5, task 3.1.
  - AC3 (no new table in either database): the pg_tables before/after comparison in every case, plus task 2.3's live `\dt` evidence.
- **Round-3 change request resolved:**
  - D4 case 3 now uses no default port. It prints `case 3 SKIPPED (BACKEND_PORT not set)` when `BACKEND_PORT` is unset.
  - D5 states the same rule.
  - Standing constraint C14 in tasks.md exports `BACKEND_PORT=10468` (matches `workflow-state.md`) with `E2E_PROBE_BACKEND_DB=helio_hel2129` and `E2E_PROBE_OTHER_DB=helio_hel2129_other` for tasks 1.1, 2.1, 2.2 and 2.3.
  - The round-3 note about case 2's before-listing is resolved: it is taken after the setup create.
- **Independent walk of the proof. Each mutation is caught by a non-vacuous case:**
  - The unchanged probe goes red in cases 1, 2 and 3. It leaks `e2e_guard_probe` (and `users` when that table was absent).
  - Mutation (a) goes red in cases 1 and 3. Mutation (b) goes red in case 2 (`users` or its row is gone). Mutation (c) goes red in case 1, and in case 2 as well, which the "at least" wording allows.
  - The clean-start precondition plus the per-case restore mean a red case cannot make later cases vacuous. The restore is safe because it drops only tables the precondition proved were absent.
  - Case 2's `DROP TABLE IF EXISTS` in its `finally` handles mutation (b) cleanly.
  - The equal-names refusal stops case 2 from acting on the backend's real `users`.
  - The self-test runs the probe with the `new` form against the real `db.cjs`. With the URL unset, case 1 is refused before psql starts, so the shared `helio` database cannot be reached.
- **No placeholders, TODO or TBD** in proposal, design, tasks or spec (grep found none). I found no contradiction between proposal, design, tasks and spec. The non-goals keep HEL-2130 and CI wiring out of scope.

### Verdict: CONFIRM

### Non-blocking notes
- **Keep the user-cleanup marker.** Keep the `// e2e-user-cleanup: reviewed — deleted by exact id below` comment on the register line (dbGuardProbe.mjs:52) when that code moves into the `try`. Without it, `scripts/check-e2e-user-cleanup.mjs` flags the `/api/auth/register` site, because there is no `recordRegisteredUser(` within 40 lines.
- **Schema-qualify the table names.** D1 checks `to_regclass('public.<t>')` and D4 lists `pg_tables WHERE schemaname = 'public'`, but the creates and drops are unqualified. Using `public.e2e_guard_probe` and `public.users` keeps the check, the create and the drop on the same object, even if a `$user` schema appears in the search_path.
- **Edge case in teardown.** If `res.json()` throws after a 201, `user` stays undefined and the probe user cannot be deleted by id. This is a rare edge and not required by any AC.
- **Gap carried from round 3.** No case proves the probe user is deleted on a failure that happens after registration succeeds.
- **Task 1.1 assumes the databases are absent.** It runs `createdb` unconditionally; if either database already exists from an earlier attempt, `createdb` fails. Task 4.1's claim that the orchestrator drops both databases at Delivery belongs to the orchestrator; it should actually do it.
