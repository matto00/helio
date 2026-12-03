# Driver brief (binding on every sub-agent of HEL-1966)

Treat every driver statement as a claim to verify, not a fact.

## Naming
- Never write the file-length cleanup epic's id (the HEL number the wave tickets' parent title starts with) in a PR
  title, branch name, commit message or Linear comment. PR title: "HEL-1966 Split features/pipelines state and
  services files over 400 lines (wave 3b)". PR body: "Closes HEL-1966" and the one "Part of" line the driver
  specified, nothing else naming it. Branch: `task/split-pipelines-state-files/HEL-1966`. Commit prefix `HEL-1966`.
  Change no Linear issue other than HEL-1966.

## Scope and method
- Scope: the 20 files listed in design.md (re-measured at a6aaa3a54). Excluded: JSON fixtures. Out of scope:
  `features/pipelines/ui/` subfolders (sub-wave 3c).
- Every resulting file at or under 400 lines. Structure only, behaviour-preserving. A bug found while splitting becomes
  a follow-up triage escalation to the orchestrator, never an inline fix.
- Reuse sub-wave 3a's method and proof tooling: `openspec/changes/archive/2026-12-03-split-frontend-src-files/` and
  the main checkout's `.concertino/runs/HEL-1947/evidence/scratch/` (copy scripts into this lane's scratch before
  adapting; never edit the originals).
- Name pins: grep each moved file's path before moving it; update references in the same PR.
- Avoid new lint-disables where a shared mock helper works; name any kept in the PR body.
- Executor command shape: separate Write/Edit calls for file edits; no compound python in-place edits, no touch+rm
  chains, no output redirected into the change dir.

## Constraints
- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy, ...), not even
  to compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open
  `scripts/concertino/.concertino.env` either (scripts may read it). Start servers only via start-servers.sh
  (exception for `npm run e2e:prod-build`: stop-servers.sh, then `DEV_PORT=<dev> BACKEND_PORT=<backend>
  scripts/e2e-backend.sh lane-start` with the lane DATABASE_URL, DB_USER=$USER and ANTHROPIC_API_KEY empty, then
  stop-servers.sh). Never copy env files or any tree containing one (no cp -r/cp -a/rsync/hardlinks of
  scripts/concertino/, a worktree, or the repo). To compare against another commit use
  `git worktree add --detach <scratch-path> <sha>` (removed with `git worktree remove` after) or
  `git show <sha>:<path>`; never git archive into scratch.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (`<<'EOF'`).
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with stop-servers.sh; delete
  test residue with buildUserDeleteSql by exact id; plain emails.
- C4: jest 3 workers, Playwright 2 workers TOTAL (never two Playwright batches at once), sbt -J-Xmx3g, nice -n 19.
- C5: Bash timeout 600000; never a background run past the tool timeout.
- C6: budget exhausted means escalate (one extra round only for a narrow, named defect).
- C7: the auditor merges only with `gh pr merge --squash --match-head-commit <sha>`, never --auto.
- C8: no prod, no release, no concertino sync, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C10: cleanup from the main checkout; stop every server any sub-agent started by exact PID; leave no background
  watcher running.
- C11: known flakes (match on title): hel1584:493, hel1668-phone-sheet:184 and :217, hel1665-home-phone-stability:437,
  hel1665-home-phone-stability-dark-summary-first:33 "Home data before the web font" (any width/theme, HEL-1850);
  candidates hel1656-pull-to-refresh:340, hel1684-draft-structural:427 and "add step: Discard restores the saved
  pipeline with no request", hel1668-schema-panel-copy:112, hel1791-compact-counter-stack-height:290,
  hel1582-mobile-pipeline-motion-and-states:244, hel1572-appearance-preferences:126,
  hel1575-dashboard-tabs-dot-away:117, the HEL-1582 "N fields" panel tests at 390x844 and 768, AuthoringTelemetrySpec
  "accepts rejected and emits a correlated telemetry line", RowCapRunSpec large-read permit test (HEL-1971), and a
  backend job hitting ci-sbt's 660 s deadline with no failing test. An e2e job hitting its 25-minute timeout with no
  failing test, or an infra failure, counts as an unlisted failure. An unlisted CI failure unrelated to the diff gets
  ONE literal `gh run rerun --job <id>`, named in the PR; a second parks. If the permission system refuses a command,
  do not retry or work around it: park and report.
- C12: red first, with mutations; run full spec files; commit red output as .txt (`*.log` is gitignored). For this
  refactor, design D6 base evidence plus the proof-red arms replace red-first.
- C13: ALL scratch and tool output in the MAIN checkout's `/home/matt/Development/helio/.concertino/scratch/HEL-1966/`,
  never /tmp, never inside the worktree. Exception: TMPDIR for git-hook runs and test-gate-in-isolation.sh is
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1966`. Anything a
  follow-up must reference goes into `.concertino/runs/HEL-1966/evidence/`.
- C14: lane-private DB `helio_hel1966` (createdb; drop at Delivery). Backend/Flyway need
  `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1966` with `DB_USER=$USER`; verify what
  `e2e/support/db.cjs` accepts before reusing that value there. Export DATABASE_URL in the SAME command as
  start-servers.sh, Playwright, every e2e cleanup step and every jest/commit-hook run that touches a DB
  (e2e/support/db.cjs silently falls back to the shared dev DB when unset).
- Shared Playwright MCP browser: before any UI result, check for an open dialog and that the page is on YOUR dev port
  (7398); never navigate a page on another lane's port; discard drafts before navigating away.
- e2e and the model key: if insight/ask e2e specs are in the run, restart the backend keyless (C1 exception) first.
- Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR; lint and scan findings this PR causes
  are fixed in this PR.
- Follow-ups: raise a follow-up triage escalation to the orchestrator; never file tickets yourself. Emit only event
  kinds emit-event.sh documents.
- Models: opus for evaluator and skeptic, sonnet for executor and auditor.
- Poll inside your own turn; never end a turn with "waiting"; keep each polling loop under the Bash timeout.
