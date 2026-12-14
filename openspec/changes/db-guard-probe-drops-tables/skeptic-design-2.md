## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` -> `READY ... branch=task/db-guard-probe-cleanup/HEL-2129`. HEAD 5fd3dd0da; the change
  dir is the only untracked path, and no code has changed.
- Probe ground truth (`e2e/support/dbGuardProbe.mjs`, 88 lines): lines 45-47 create `e2e_guard_probe` on LANE and
  `users` plus `e2e_guard_probe` on OTHER with `IF NOT EXISTS`. Nothing is dropped. The user delete (line 87) runs only
  on the success path, so a non-201 register (line 58) or a `fetch` rejection skips it. `admin()` (39-44) names its
  database explicitly, independent of the `DATABASE_URL` that `runCase` mutates, so a `finally` teardown through it
  reaches the right databases. Design Context is accurate. The ticket's own description leaves out `e2e_guard_probe` in
  the other database, and the proposal and design correct that.
- `package.json:61`: `check:e2e-db-guard:selftest` = `node e2e/support/dbGuard.selftest.mjs`. Nothing under `.github/`
  references it, so it is not in CI, as the design says. The `&&` chain in D4 is consistent with sibling scripts (`:64`).
- `e2e/README.md:232-234` is the probe paragraph that D5 edits. It does not mention created tables, so the AC2 gap is
  real.
- `openspec/specs/e2e-seed-database-guard/spec.md` exists with three requirements. The delta ADDs a fourth with three
  scenarios, which is well-formed.
- Round-1 change requests, checked against the revised text:
  - CR1 (clean-start precondition plus cleanup task) is addressed in D4 and task 1.2.
  - CR2 (case 2: to_regclass check, plain CREATE, drop only its own table, refuse equal names) is addressed in D4.
  - CR3 (explicit `case 3 SKIPPED` line, case 3 required in evidence, case-to-mutation mapping) is addressed in D4 and
    tasks 1.1, 2.1 and 2.2.
  - The round-1 notes on the D3 port choice, the case 2 port, and the README "emptied" wording are also taken.
- AC coverage: AC1 is covered by D1/D2 and tasks 2.1/2.2, AC2 by D5 and task 3.1, AC3 by D4 and task 2.3. There are no
  TODO/TBD items, no contract or schema impact, and no scope drift.

### Verdict: REFUTE

D1/D2 (the probe fix) are sound. The revised proof design, however, contains an internal contradiction: the
clean-start precondition added in round 1 makes some of the required evidence impossible to produce as tasks 1.1 and
2.2 describe it.

### Change Requests
1. **D4's per-case precondition contradicts the red-run and mutation evidence that tasks 1.1 and 2.2 require.** D4
   checks the clean-start precondition "before every case", and "a leftover fails the run". The cases run in sequence
   (1, 2, 3).
   - **Red run (task 1.1).** Case 1 runs the unchanged probe, which leaks `e2e_guard_probe` into both databases and
     `users` into the other.
   - **Mutation (a) (task 2.2).** Case 1 leaks `e2e_guard_probe` in the same way.
   - **What happens next, in both runs.** The precondition before case 2 fails. Either the run stops, so case 3 never
     executes, or it continues and every later case starts dirty and is vacuous.
   - **What the tasks still demand.** Task 1.1 requires the red run "with case 3 executed (not skipped)". Task 2.2
     requires mutation (a) to go "red in cases 1 and 3" with "each run with case 3 executed". Neither can be produced.
     An implementer has to choose between faking the evidence and adding undocumented cleanup, which is exactly the
     masking risk round 1 closed.

   Required: D4 specifies one of these two options, and tasks 1.1/2.2 are worded to match.
   - **(i) The self-test restores its own clean state after each case.** After a case's after-listing (and its
     verdict) is recorded, it drops, by exact name, only the tables in {`e2e_guard_probe` in both databases, `users` in
     the other database} that were absent in that case's before-listing and present after it. This is safe because the
     precondition proved them absent. It prints a "case N: removed leaked <table> from <db>" line, and that cleanup
     never changes the case's verdict.
   - **(ii) A case-selector argument.** Each case runs in its own invocation, with the task 1.2 cleanup between
     invocations.

   Also state that case 2's own `users` drop in its `finally` tolerates mutation (b) having already dropped it, for
   example `DROP TABLE IF EXISTS` on a table it created. Otherwise the mutation-(b) run errors in teardown instead of
   reporting a clean red.

### Non-blocking notes
- Case 3 assumes the backend on `BACKEND_PORT` serves `E2E_PROBE_BACKEND_DB`. If it serves a different database, the
  probe's exact-id user delete targets the wrong database and leaks a user. Consider asserting after register that the
  registered user is present in `E2E_PROBE_BACKEND_DB`, and failing (named) if it is not. The probe already prints that
  count.
- Mutation (c) also makes case 2 red (the probe's `e2e_guard_probe` leaks there). The mapping reads as "at least"; say
  so, so that an extra red case is not mistaken for a wrong-reason failure.
