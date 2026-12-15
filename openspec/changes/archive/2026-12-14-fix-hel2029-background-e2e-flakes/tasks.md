## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env); no env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy a directory containing an env file. Start servers only via scripts/concertino/start-servers.sh (exception: keyless backend via stop-servers.sh then `DEV_PORT=7583 BACKEND_PORT=10490 scripts/e2e-backend.sh lane-start` with the lane DATABASE_URL, DB_USER=$USER, ANTHROPIC_API_KEY empty).
- [C2] Quoted heredocs only (<<'EOF'). File edits via separate Write/Edit calls (tasks.md checkboxes included); no python/perl/sed in-place edits; no shell pipes or redirects on test runs (read stdout, save evidence with Write).
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with scripts/concertino/stop-servers.sh; any load generator, busy loop, fixture server or wait loop you start is stopped by exact PID before you hand back; never write an open-ended wait loop.
- [C4] Playwright 2 workers TOTAL (never two Playwright batches at once), jest 3 workers, `nice -n 19`; sbt only as `nice -n 19 sbt -J-Xmx3g`.
- [C5] Bash timeout 600000; never a background run past the tool timeout.
- [C6] Lane-private DB helio_hel2151 (createdb if missing). Export DATABASE_URL (verify the form e2e/support/db.cjs and the backend accept; the backend has needed jdbc:postgresql://localhost:5432/helio_hel2151?user=$USER) in the SAME command as start-servers.sh, every Playwright run and every DB-touching jest/hook run. Ports: dev 7583, backend 10490.
- [C7] Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- [C8] Scratch and tool output only in /home/matt/Development/helio/.concertino/scratch/HEL-2151/ (never /tmp, never in the worktree); TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2151 only for git-hook runs and test-gate-in-isolation.sh. No repo-tree copies into scratch (use `git worktree add --detach` and remove it after).
- [C9] Red first: commit the raw red runner stdout (.txt) before implementation; mutations for every guard; run full spec files.
- [C10] No .github/workflows edits (lane C HEL-2130 owns them); no shard-weight regeneration (HEL-2152); no prod, release, concertino sync or MCP deploy; no claude.ai session link in commits or PRs.
- [C11] A raised timeout alone is not a fix; `test.setTimeout` may only go down.
- [C12] A permission refusal parks: never retry it in another shape. Follow-ups are raised as escalations, never filed.
- [C13] Shared Playwright MCP browser: only your own dev port; check for open dialogs first.
- [C14] Any file this change creates or grows past ~400 lines is split in this change.
- [C15] (amended by owner ruling `amend-c15`, 2026-12-14) No share-view stall fails a test: proven by the same D1 probe, same settings, in every environment where the pre-fix probe hit, with the pre-fix stall rate recorded and post-fix zero test failures over a justified iteration count (design D5a). The guard keeps its teeth: a page that hangs on both opens still fails the test within the bound (shown by a mutation or forced double stall), the retry stays single, and no test timeout is raised. Re-measure after the next Playwright/Chromium upgrade: HEL-2158.

## 1. Evidence and red

- [x] 1.1 Re-verify the design.md "What Planning established" trace facts from the downloaded artefacts in `.concertino/scratch/HEL-2151/ci/` (do not copy them unverified); add the runner CPU model for each failing job; write `measurements.md` section 1.
- [x] 1.2 Tabulate `HEL2029-PERF` maxMs/longTasks and runner CPU model from at least 15 recent main e2e job logs that ran editor-share (passing and failing) into measurements.md section 3.
- [x] 1.3 Bring up the lane stack (lane DB, start-servers.sh with ports 7583/10490) and run both named spec files once as-is; save raw stdout.
- [x] 1.4 Build the D1 hang probe: bounded responsiveness check; on a hit, each capture step raced against a timer ((a) CDP `Debugger.pause` stack, "did not return" recorded; (b) pending URLs fetched from Node with a timeout, Vite answered yes/no; (c) crash event and a new-page evaluate in the same context); tracing on, plus a tracing-off arm; with and without CPU throttling (state rate and iteration counts). Classify every hit by the D1 table. Commit the raw red output (.txt) showing captured hits and the pre-fix hit rate, or the bounded no-repro record.
- [x] 1.5 If 1.4 did not reproduce locally: open the PR as a draft (D5) with the probe, collect the CI result and pre-fix hit rate, record run ids.

## 2. Root cause and fix of the share-view hang

- [x] 2.1 State the probe-confirmed root cause (H1/H2/H3 or other) with the captured stack/requests in measurements.md section 2.
- [x] 2.2 Implement the fix at that cause (D2). H1: red-first jest test plus product fix plus a `dashboard-backgrounds` spec delta (remove `skip_specs`) and update proposal.md Capabilities. H2/H3: the test-side change the probe proved removes the stall.
- [x] 2.3 D3: a pre-screenshot responsiveness check (the load-bearing guard, bounded evaluate raced against a timer, message naming the step and page) plus explicit screenshot timeouts as a backstop, in both named files (shared helper if used there); keep `test.setTimeout` at or below 180 s.
- [x] 2.4 Mutation: induce a main-thread block in the viewer page (fire-and-forget `while (true) {}` via an unawaited evaluate), tracing enabled as configured; show the guard fails in seconds naming the step; also record whether the screenshot timeout alone bounds it. Commit the raw output.
- [x] 2.5 C15 / D5a (as amended): re-run the D1 probe post-fix with the same settings in every environment where it hit pre-fix (a draft-PR push if CI-only); zero test failures; iteration count justified against the pre-fix rate in measurements.md.
- [x] 2.6 Amended C15 teeth: show by mutation or forced double stall that a viewer hanging on both opens fails the test within the bound (naming the step), that the retry is single, and that no test timeout was raised; commit the raw output. Name HEL-2158 in measurements.md.

## 3. Scroll budget

- [x] 3.1 CI probe (via the draft PR) measuring the scroll on the gradient board and a plain (`NONE`) board, several passes each, same job; record per-pass numbers and the runner CPU model in measurements.md section 3.
- [x] 3.2 Decide real-cost vs noise from 1.2 + 3.1 and state it with the numbers.
- [x] 3.3 Implement per D4 (product fix plus first-failing budget, or the robust check).
- [x] 3.4 Mutation: a deliberate slowdown makes the new check fail; commit the raw red output; the unmutated check passes.

## 4. Proof and cleanup

- [x] 4.1 Remove every probe spec/commit artefact from the branch (no probe file left in `e2e/`).
- [x] 4.2 Local: `--repeat-each=10 --workers=2` for each named file, all pass; record runtimes before/after in measurements.md section 4 (runtime must not grow much).
- [x] 4.3 Run the other eight hel2029 spec files once if any shared helper changed. (No shared helper changed: `hel2029-backgrounds.ts` is untouched; only two new support files were added.)
- [x] 4.4 Lint, typecheck, prettier on touched files; pre-commit hook passes.
- [x] 4.5 Stop every server/process you started by exact PID (stop-servers.sh for the stack); confirm nothing of yours is left running.
