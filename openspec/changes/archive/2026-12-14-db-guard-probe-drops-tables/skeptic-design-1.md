## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` -> `READY ... branch=task/db-guard-probe-cleanup/HEL-2129`.
- Ticket premise against `e2e/support/dbGuardProbe.mjs` (88 lines at HEAD 5fd3dd0da): lines 45-47 run
  `CREATE TABLE IF NOT EXISTS e2e_guard_probe` on LANE and `users` + `e2e_guard_probe` on OTHER; nothing is ever dropped;
  the user delete (line 87) is on the success path only, so a register non-201 (line 58) or a `fetch` rejection skips it.
  The ticket understates this (it omits `e2e_guard_probe` in the other DB); proposal/design state it correctly.
- Why `users` exists in OTHER: `db.cjs` `anchorGuardSql` (lines 89-95) runs `SELECT 1 FROM users WHERE id = ...` before
  the write, so case 2 needs the table to refuse for the right reason. Design Context is accurate.
- `admin()` uses an explicit db name with `-h localhost`, independent of the `DATABASE_URL` that `runCase` mutates, so a
  `finally` teardown through `admin()` reaches the right databases. D2 is implementable as written.
- `package.json:61` `check:e2e-db-guard:selftest` = `node e2e/support/dbGuard.selftest.mjs`; that file is 313 lines, so
  D4's new file (to stay under ~400) is justified.
- README lines 232-234 are the probe paragraph D5 edits; they say nothing about created tables (AC2 gap is real).
- AC coverage: AC1 -> D1/D2 + tasks 2.1/2.2; AC2 -> D5 + task 3.1; AC3 -> D4 cases + task 2.3. No scope drift; no
  contract/schema impact (test tooling only). No TODO/TBD placeholders.

### Verdict: REFUTE

The probe fix (D1/D2) is sound. The proof design (D4, tasks 1.1/2.1/2.2) can pass vacuously, and the new self-test can
itself do the harm the ticket is about.

### Change Requests
1. **The self-test must require a clean starting state, or every green and every mutation is vacuous.** Task 1.1 runs
   the self-test against the unchanged probe; that red run leaves `e2e_guard_probe` in both lane DBs (and `users` in
   `helio_hel2129_other`, from the old line 47). After that, the fixed probe (D1) sees those tables as pre-existing,
   reuses them and drops nothing, and D4's before/after `pg_tables` comparison is equal whether or not teardown works:
   2.2 mutations (a) "remove the drops" and (c) "teardown off the failure path" would stay green. Required: (a) D4
   specifies that before each case the self-test asserts `e2e_guard_probe` is absent from both DBs and `users` is absent
   from the other DB (except the table case 2 creates), and FAILS loudly (not skips) naming the leftover table and DB;
   (b) tasks.md adds a step between 1.1 and 2.1 that drops the red run's leftovers from `helio_hel2129` and
   `helio_hel2129_other` only, by exact table name (`e2e_guard_probe` in both, `users` in the other only — never
   `users` in `helio_hel2129`, which is the backend's real table), and records `\dt` table names before/after that
   cleanup in the evidence.
2. **D4 case 2 must not create or drop a `users` table it did not create.** As written the self-test creates `users` in
   `E2E_PROBE_OTHER_DB` "first" and "then drops its own `users`". Pointed at a database that already has a real `users`
   table, a `CREATE TABLE IF NOT EXISTS` reuse followed by that drop destroys it; a plain `CREATE` fails confusingly.
   Required: D4 states the self-test checks `to_regclass('public.users')` in the other DB first and refuses (non-zero,
   named) if it exists, uses a plain `CREATE TABLE`, and drops only a table it created. Also refuse when
   `E2E_PROBE_BACKEND_DB` equals `E2E_PROBE_OTHER_DB` (the cases are meaningless and case 2 would act on the backend's
   real `users`).
3. **Case 3 must be proven to have run, not silently skipped.** D4 runs case 3 only when `GET /health` answers, and the
   Risks section says the evidence run "must include case 3", but no task enforces it. Required: D4 says the self-test
   prints an explicit `case 3 SKIPPED (no backend on BACKEND_PORT)` line, and tasks 2.1 and 2.2 state that the saved
   green output and each mutation's output must show case 3 executed (not skipped). State which mutation each case is
   expected to catch (a: cases 1 and 3; b: case 2; c: case 1) so a mutation that turns red for the wrong reason is
   visible.

### Non-blocking notes
- D3: say how the unused port is chosen (e.g. bind port 0, read the assigned port, close it) so "nothing listening" is
  not a guess at a fixed number.
- D4 case 2: say which `BACKEND_PORT` it runs with. Either works (failure path or success path), but write it down.
- D1 keeps a pre-existing `e2e_guard_probe` and TRUNCATEs it, which changes its rows; the spec only promises `users` rows
  are unchanged, so this is consistent, but D5's README text should say a pre-existing `e2e_guard_probe` is emptied.
- `--json`-style detail: the ticket's "Description" omits `e2e_guard_probe` in the other DB; no artifact change needed,
  the proposal is correct.
