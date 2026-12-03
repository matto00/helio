# Driver brief (binding on every sub-agent of HEL-1946)

Treat every driver statement as a claim to verify, not a fact.

- NEVER write the parent epic's identifier (the HEL number prefixing this ticket's Linear title) in the PR title, PR
  body, branch name, commit messages, Linear comments or any file this change adds. Call it "the parent epic".
  Closing keyword in the PR: `Closes HEL-1946` only. No Linear issue other than HEL-1946 is changed.
- Structure only, behaviour-preserving. A bug found while splitting becomes a follow-up triage item reported to the
  orchestrator, never an inline fix.
- Name-pinned guards: grep every moved file's path across the repo (scripts, .github, CI config, package.json, tests,
  docs) before moving it, and update working references in the same PR.
- e2e/support/db.cjs is safety-critical (DATABASE_URL fallback to the worktree backend/.env = the SHARED dev DB). It is
  not over the limit and must not be edited.

## Constraints

- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy etc.), not even to
  compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open
  scripts/concertino/.concertino.env either. Start servers only via `scripts/concertino/start-servers.sh`. Never copy a
  directory containing an env file (cp -r/-a, rsync, hardlinks); to compare against base use `git show <sha>:<path>`
  or `git checkout <sha> -- <paths>` into scratch via `git archive`, never a copy of the worktree.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (`<<'EOF'`), even when the body looks harmless.
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with
  `scripts/concertino/stop-servers.sh <WORKTREE_PATH> <DEV_PORT> <BACKEND_PORT>`; delete test residue only by exact id.
- C4: jest 3 workers, Playwright 2 workers TOTAL (never two Playwright runs at once), sbt -J-Xmx3g, `nice -n 19`.
- C5: Bash timeout 600000 on every long call; never leave a background run past the tool timeout.
- C8: no prod, no release, no `concertino sync`, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C11: known flakes (match on test title): hel1584 ":493", hel1668-phone-sheet "item 5: a touch tap leaves no sticky
  hover fill" (:184 and :217), hel1665-home-phone-stability :437, hel1665-home-phone-stability-dark-summary-first
  "Home data before the web font", candidates hel1656-pull-to-refresh :340, hel1684-draft-structural :427,
  hel1668-schema-panel-copy :112, hel1791-compact-counter-stack-height :290,
  hel1582-mobile-pipeline-motion-and-states :244, hel1572-appearance-preferences :126,
  hel1575-dashboard-tabs-dot-away :117, the HEL-1582 "N fields" panel tests at 390x844 and 768. If a permission
  prompt refuses a command, do not retry or work around it: stop and report.
- C13: ALL scratch and tool output in the MAIN checkout's `/home/matt/Development/helio/.concertino/scratch/HEL-1946/`,
  never /tmp, never inside the worktree. One exception: TMPDIR for git-hook runs and test-gate-in-isolation.sh must be
  outside any git repo: `TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1946`.
  Evidence a reviewer or follow-up must read is committed under this change directory's `evidence/` (as .txt).
- C14: any Playwright run, server start or DB-touching jest/hook run uses the lane-private DB `helio_hel1946`,
  exported in the SAME command: `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1946 DB_USER=$USER` for the
  backend/start-servers.sh; the same JDBC value works for Playwright and e2e cleanup: `e2e/support/db.cjs:42-46` reads
  `process.env.DATABASE_URL` and strips a leading `jdbc:` (verified by the orchestrator at planning; re-check, it is a
  claim). A Playwright run or cleanup without DATABASE_URL exported targets the SHARED dev
  DB: forbidden.
- Playwright MCP browser is shared with other lanes: check you are on YOUR dev port before any UI result.
- Fix-in-PR: any file this PR creates or grows must end at or under 400 lines (wc -l), and lint/format/scan findings
  are fixed in this PR.
