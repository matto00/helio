## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file (incl. scripts/concertino/.concertino.env); no env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never print a DATABASE_URL, only database names.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; servers only via start-servers.sh / stop-servers.sh; test users deleted by exact id with buildUserDeleteSql.
- [C4] jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; nothing backgrounded past the tool timeout; stop anything you start by exact PID.
- [C12] Red first: commit the red run as .txt evidence in the change dir before any implementation edit.
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-2129/; TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2129.
- [C14] Lane DB helio_hel2129 plus a throwaway helio_hel2129_other only; DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2129 with DB_USER=$USER exported in the SAME command as start-servers.sh and every DB-touching run. Every self-test or probe run (tasks 1.1, 2.1, 2.2, 2.3) exports, in that same command, E2E_PROBE_BACKEND_DB=helio_hel2129 E2E_PROBE_OTHER_DB=helio_hel2129_other BACKEND_PORT=10468 (this lane's backend; never rely on the probe's 10388 default). Never touch the shared dev DB `helio`.
- [C15] Edit files with separate Write/Edit calls; no python/perl/sed in-place edits; no pipes or redirects on test runs.
- [C16] Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR.

### Tests

- [x] 1.1 Create the lane DBs (`createdb helio_hel2129`, `createdb helio_hel2129_other`), start servers on helio_hel2129, write `e2e/support/dbGuardProbe.selftest.mjs` per D3/D4 (clean-start precondition, per-case restore of leaked tables, equal-name refusal, cases 1-3, explicit case 3 SKIPPED line) and wire it into `check:e2e-db-guard:selftest`; run it against the unchanged probe with case 3 executed (not skipped) and commit the red output as `red-selftest.txt` in the change dir.
- [x] 1.2 Confirm from `\dt` that the self-test's per-case restore left nothing; if anything remains (e.g. an aborted run), drop the leftovers by exact table name in the lane DBs only: `e2e_guard_probe` in helio_hel2129 and helio_hel2129_other, `users` in helio_hel2129_other only (NEVER `users` in helio_hel2129, the backend's real table); record `\dt` table names before and after as `red-leftover-cleanup.txt`.

### Probe

- [x] 2.1 Implement D1 (pre-existence check, per-table create, `created` list) and D2 (`try/finally` teardown: exact-id user delete, reverse-order drops, non-masking errors, non-zero exit) in `e2e/support/dbGuardProbe.mjs`; verify with the self-test green, with case 3 executed (not skipped).
- [x] 2.2 Mutation proof: (a) remove the drops from teardown -> red at least in cases 1 and 3; (b) drop tables regardless of pre-existence -> red at least in case 2; (c) teardown on the success path only -> red at least in case 1. Each run with case 3 executed; confirm clean `\dt` between runs per 1.2; restore and save the output as `selftest-and-mutations.txt`.
- [x] 2.3 Live evidence: `\dt` (table names only) on both lane DBs before and after a successful probe run and a forced-failure run; save as `probe-tables-before-after.txt`.

### Docs

- [x] 3.1 Update the probe paragraph in `e2e/README.md` per D5; verify `npm run format:check` and lint pass for the touched files.

- [x] 2.4 Case 3 also asserts the probe user (`hel2049-probe-` email prefix) is gone from the backend database afterwards (count before/after, deleting any leak by exact id); M2 (skip the user delete) is red, recorded in `selftest-and-mutations.txt`.

### Cleanup

- [x] 4.1 Stop your servers with stop-servers.sh; leave `helio_hel2129` and `helio_hel2129_other` in place for the evaluator/skeptic (the orchestrator drops both at Delivery); report that no process you started is still running.
