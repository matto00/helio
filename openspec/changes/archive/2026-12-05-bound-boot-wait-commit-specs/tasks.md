## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (scripts/concertino/.concertino.env included; scripts may read it, agents never open it); never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy a tree containing an env file (cp -r/-a, rsync, hardlink, git archive). Ports/DB values come from workflow-state.md. Servers start only via start-servers.sh (exception for keyless backend: stop-servers.sh, then `DEV_PORT=<dev> BACKEND_PORT=<backend> scripts/e2e-backend.sh lane-start` with the lane DATABASE_URL, DB_USER=$USER, ANTHROPIC_API_KEY empty).
- [C2] Quoted heredocs only (<<'EOF'). File edits via separate Write/Edit calls; no compound python/sed in-place edits; no output redirected into the change dir.
- [C3] No pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; servers stopped with scripts/concertino/stop-servers.sh; any fixture server or busy loop stopped by exact PID before handing back; test residue deleted with buildUserDeleteSql by exact id.
- [C4] Playwright at most 2 workers TOTAL (never two Playwright runs at once), jest 3 workers, sbt `nice -n 19 sbt -J-Xmx3g` with no shell redirect, everything under nice -n 19; loops are sequential runs.
- [C5] Bash timeout 600000; chunk long loops under it; never a background run past the tool timeout.
- [C12] Red first: each probe/base-red run is recorded and committed as .txt before any fix code; any guard must be failable by mutation. If the pre-commit hook refuses a red commit, keep the .txt and say so in the PR.
- [C13] Scratch/tool output only in the MAIN checkout's .concertino/scratch/HEL-1988/ (never /tmp, never in the worktree); TMPDIR for git hooks and test-gate-in-isolation.sh = /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1988. To compare against another commit use `git worktree add --detach <scratch-path> <sha>` and `git worktree remove` it after.
- [C14] Lane-private DB helio_hel1988 (JDBC form `jdbc:postgresql://localhost:5432/helio_hel1988?user=$USER` or DB_USER set; verify what e2e/support/db.cjs accepts), exported in the SAME command as start-servers.sh, every Playwright run, every e2e cleanup and every DB-touching jest/hook run.
- [C15] No spec is changed unless its base is shown red under a named condition; a spec that cannot be shown red is listed in the audit and left unchanged. No cause-specific fix without a reproducing condition: otherwise ESCALATE (instrument-only / ci-evidence-fix / halt).
- [C16] CI logs/artifacts read-only (`gh run view`, `gh api`); never trigger or rerun a main workflow run.
- [C17] Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- [C19] Export `DEV_PORT=7420 BACKEND_PORT=10327` in the same command as every Playwright run (playwright.config.ts defaults DEV_PORT to 5173 and only warns), so evidence is measured against this lane's servers.
- [C18] Shared Playwright MCP browser: check for an open dialog and that the page is on this lane's dev port before any UI result; never navigate another lane's port.

## 1. Probe hel1763 (no fix yet)

- [x] 1.1 Download run 47578386499's `playwright-report-shard-5` (id 15958540239), both `playwright-json-shard-5` artifacts and `e2e-runner-shard-5` into `.concertino/scratch/HEL-1988/` (read-only `gh api`). Summarise: did the trace survive; timeline of goto -> spine rows -> sheet open -> preview request(s) -> chart chunk -> canvas; runner load; neighbouring tests overlapping on the other worker.
- [x] 1.2 Add a read-only diagnostic recorder for hel1763 (asserts nothing) and reproduce locally per design.md Decision 1 (conditions (i), (ii), (iii)); record every condition tried with runs/failures and the late stage of each red run in `probe-hel1763.txt` (committed).
- [x] 1.3 State the root cause with evidence (CI + local), and whether it matches HEL-1850's (app boot after commit). If no condition reproduces: ESCALATE (instrument-only / ci-evidence-fix / halt) before any fix.

## 2. Probe hel1631 (no fix yet)

- [x] 2.1 Download run 47593711850's `playwright-report-shard-7` (id 15963858682), `playwright-json-shard-7`, `e2e-runner-shard-7`; record when the stray `GET .../steps/:stepId/preview` was issued relative to the Step 4 click, `Destination field` visible and the first fill.
- [x] 2.2 Read the product code issuing that request; decide test race vs product race with evidence; try to reproduce locally under the Decision 1 conditions. Record in `probe-hel1631.txt` (committed).
- [x] 2.3 Product race: write a red-first, mutation-failable jest test and fix only if small; otherwise report with evidence (no ticket filed). Test race: proceed to 4.

## 3. Audit the waitUntil "commit" specs

- [x] 3.1 For each of `hel1562-landing-page`, `hel1634-logout-user-switch`, `hel1678-home-large-font`, `hel1724-panel-stack-ready`, `support/hel1665-home-phone-stability.ts` (its callers), and `hel1633`/`homeLoadProbe`/`homeBootTimeline` (already fixed): record each `commit` navigation, the first assertion after it, its timeout, and whether the weakness applies.
- [x] 3.2 For each with the weakness: run the full spec file on base under condition (i) (and (ii) if needed); record runs/failures. Red -> in scope for 4; not red -> listed as unchanged.
- [x] 3.3 Write `audit.txt` (committed) with every spec in scope, weakness yes/no with line, red/green result, changed yes/no.

## 4. Fix

- [x] 4.1 For each spec shown red: apply the fix at its confirmed cause (HEL-1850 pattern: bounded 30 s messaged wait registered before the triggering action; asserted check keeps its own window; timeline recorder where it helps). Extract a shared helper if two or more specs need the same wait (Decision 5).
- [x] 4.2 Keep each spec's guarantee: for readiness/timing specs, show the spec's mutant or failure mode still fails after the fix (`.txt`).
- [x] 4.3 Mutation check per fix: revert the fix under the reproducing condition and show red again (`.txt`).
- [x] 4.4 No file created or grown past ~400 lines (split in this PR if so).

## 5. Verify

- [x] 5.1 Per changed spec: base failure count vs fix failure count under the same named condition, same number of runs, committed as `evidence-<spec>-base-red.txt` / `evidence-<spec>-fix-green.txt`.
- [x] 5.2 Per changed spec: the full spec file passes 10 sequential unloaded runs (`--workers=2`, `nice -n 19`), recorded.
- [x] 5.3 If a shared helper changed: `hel1633-panel-grid-ready` and the four `hel1665-home-phone-stability-*` parts pass once each.
- [x] 5.4 lint, typecheck, format:check pass; affected jest suites pass if product code changed.
- [ ] 5.5 PR body: the audit table, each root cause, the C11 note that hel1763:158 and hel1631:48 stay on the driver's known-flake list until this merges (the driver removes them), and any reported product bug.
