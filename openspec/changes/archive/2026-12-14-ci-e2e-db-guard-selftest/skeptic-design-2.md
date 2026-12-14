## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 1a3c8c17a7e2afb688ab14fd26fc130dacbc959e. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

**The round-1 change requests**

- **CR1 (drop D3): addressed.**
  - D3 is now "no new code; its anchor is measured".
  - Task 3.2 says "No register fallback (D3)".
  - Task 1.1 records the anchor with `SELECT id FROM users LIMIT 1`.
  - Proposal bullet 2 now covers the summary and `DB_USER` only.
  - The spec scenario lists "an empty `users` table" as a strict failure, which is right now that there is no fallback.
  - One leftover phrase remains (see notes).
- **CR2 (summary shape): addressed, option (a).**
  - D2 changes `dbGuard.selftest.mjs`'s summary from `N passed, M failed` (currently `:312`) to `N passed, M failed, K skipped`.
  - It names the exact CI log lines that prove execution.
  - The probe summary at `dbGuardProbe.selftest.mjs:224` already has that shape.
- **CR3 (outer vacuity check): addressed.**
  - D5 step 5 fails on any `/skip/i` line other than an exempt `^\d+ passed, 0 failed, 0 skipped$` summary.
  - It requires exactly two such summaries, which catches an `a && b` chain cut short (`package.json:61`).
  - M6, with the `E2E_DB_GUARD_SELFTEST_CMD` override, proves the check fails on its own.
  - I grepped every `record(`/`verdict(` case name and every log string in both self-tests, the probe, `db.cjs` and `userCleanupCore.cjs`. The only `skip` hits are the four real skip sites (`dbGuard.selftest.mjs:255,304`, `dbGuardProbe.selftest.mjs:26,194,197`) and comments. So the check will not false-positive on today's green output.
- **CR4 (trap structure and M5): addressed.**
  - `finish()` saves `rc=$?` first, then drops the database, checks the `pg_database` count, and exits with `rc`.
  - M5 is "remove the `dropdb` line from `finish()`".
  - Under `set -e`, a failing `dropdb` or `psql` inside the trap exits non-zero, so a failure is never masked.
- **Round-1 notes: picked up.**
  - The empty strict value is a usage error (D2 and task 3.1 agree).
  - The probe uses `DB_USER ?? USER`. I checked this against `dbGuardProbe.mjs:94`, where `DB_USER` is forced to `$USER`, and against `db.cjs` `credentialEnv`, which sets `PGUSER` from `DB_USER`. In CI the forced value is `runner`, so the fix is needed for a truthful log.
  - Tasks 6.0 and Risks name the draft PR as the delivery PR.
  - The HEL-2150 closing comment mentions the host-job deviation.

**Fresh review**

- **HEL-2150 (Linear):** its three ACs match `ticket.md` word for word.
- **The host job runs on every PR.**
  - `e2e-prod-build` (`ci.yml:860`) has no `if:`.
  - The workflow triggers on `pull_request` to main.
  - The job is in `ci-complete.needs`.
  - Its env has `DATABASE_URL=jdbc:postgresql://localhost:5432/helio`, `DB_USER`/`DB_PASSWORD` `helio`, and `BACKEND_PORT: 8080`.
  - `e2e-setup` runs root `npm ci` and "Wait for backend health", so Flyway has seeded the V10 system user before the step.
  - D6 adds `PGUSER`/`PGPASSWORD`, which the libpq-only `admin()` helpers in the probe and self-test need.
- **D4 placement:** the port check runs before `createRequire` and any `admin()` call. That satisfies "before it creates any table or contacts any backend".
- **Mutations cover each change:** R1 and M1 (fallback), R2 and M2 (drop), M3 (default port), M4 (strict), M5 (trap), M6 (outer check), M7 (strict value).
- **Driver requirements are each planned:**
  - strict mode plus the outer check, so a skipped case fails;
  - a green CI log with `0 skipped`;
  - R1 and R2 as separate pushes, each waited to completion, because `cancel-in-progress` is true for PRs (`ci.yml:16-18`);
  - the runtime printed by the step through `SECONDS`.
- **No other consumer parses the guard summary:** a repo grep for `dbGuard.selftest`/`dbGuardProbe` outside the change and archive dirs finds only `package.json:61` and `e2e/README.md`.

### Verdict: REFUTE

### Change Requests

1. **Tasks 1.1 and 5.2 (M3) run the default-port hazard this change exists to remove, with no guard.**
   - Task 1.1 says "also run the unchanged probe with `BACKEND_PORT` unset (it targets 10388)". M3 restores `?? "10388"` and runs case 0, which spawns the probe with no port.
   - Lane backend ports are assigned per lane (this lane has `BACKEND_PORT: 10469`). If another lane's backend is listening on 10388 when either step runs, the probe registers a `hel2049-probe-` user in that lane's database (`dbGuardProbe.mjs:73-84`).
   - Teardown deletes that user only from `LANE` (`:114-117`), so the user is left behind in a database this lane does not own. That is exactly the HEL-2150 defect, triggered by our own proof.
   - Port 10388 is free right now (`ss -ltnH 'sport = :10388'` is empty), but the plan cannot rely on that at execution time.
   - Required: add a precondition to task 1.1 and to M3. Immediately before each run, `ss -ltnH 'sport = :10388'` must print nothing, and the step stops if it does. Record the empty output in `red-before.txt` and `mutations.txt`.
   - Better still, the executor first binds 10388 with a throwaway listener it controls that refuses or answers non-201. The probe then provably talks to nothing real, and stopping it afterwards is the executor's own process.

2. **D5 steps 4 and 5 can be read two ways: is the captured output echoed when the self-tests fail?**
   - D5 says output is "captured to a file … and echoed to the log in full". Under `set -euo pipefail`, the natural implementation `cmd >"$f" 2>&1` followed by `cat "$f"` exits at the failing command, before the echo.
   - The red CI runs (R1 and R2, tasks 6.2 and 6.3) would then show no case lines. Those runs are the driver-required evidence ("record run URL and log excerpt").
   - Specify that the self-tests' output reaches the step log on failure as well as on success. For example, `cmd 2>&1 | tee "$f"` under `pipefail`, with the exit status captured explicitly (`set +e` around it, or `|| rc=$?`). Also say that the vacuity check runs only when `rc` is 0 and that the script exits with `rc` otherwise.
   - Add a check to M1 or M5 that the red local output contains the failing case's `FAIL -` line.

### Non-blocking notes

- D1's first sentence still says "(and, on a fresh database, the matching-user case of the guard self-test) needs a running backend". After D3 it needs only a Flyway-migrated database. The task 3 heading "Strict mode and backend-anchored matching user" is stale in the same way. Reword both.
- D2's `DB_USER ?? USER`: `runCase` writes `DB_USER` into `process.env` with `Object.assign`, so read the original value once at startup rather than inside `runCase`. Re-reading it each time is harmless today, because it would read back the same value, but it is easy to get wrong.
- In `finish()`, consider `dropdb … || rc=1` so the "not dropped" message still prints when `dropdb` itself errors. As planned, `set -e` exits non-zero without the message.
- `E2E_DB_GUARD_SELFTEST_CMD` should run as a plain argv or `bash -c` of a fixed default. Never `eval` it.
