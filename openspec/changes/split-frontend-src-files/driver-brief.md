# Driver brief (binding on every sub-agent of this run)

Deliverable: sub-wave 3a, ticket HEL-1965 (child of HEL-1947). Run directory and worktree are HEL-1947's.
Treat every driver statement as a claim to verify, not a fact.

## Ticket and naming

- Never write the parent epic's id (the number in HEL-1947's title prefix) anywhere: PR title, PR body, branch name,
  commit messages, Linear comments, committed files. Call it "the parent epic".
- PR title: `HEL-1965 Split features/panels files over 400 lines (wave 3a)`. Commit prefix `HEL-1965`.
- PR body: `Closes HEL-1965` and `Part of HEL-1947`. Never `Closes HEL-1947`.
- The branch was renamed to `task/split-panels-files-over-400/HEL-1965` so it does not carry HEL-1947's id (Linear
  links a branch by the id it contains and can close that issue on merge).
- Only HEL-1947 and HEL-1965 may be changed in Linear. Folded tickets (HEL-1885, HEL-795, HEL-1695 split part,
  HEL-1673 PanelList half) are listed in the PR body and hand-back only.

## Method

- Structure only, behaviour-preserving. A bug found while splitting is reported to the orchestrator for follow-up
  triage, never fixed inline.
- Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR. Lint and scan findings this PR
  causes are fixed in this PR.
- Evidence (replaces red-first C12 for this pure refactor): (a) jest identical multiset of test titles before vs
  after, same or more tests; (b) public exports importable from current paths, export-surface diff before/after;
  (c) typecheck, lint zero warnings, Prettier, full jest green; (d) visual spot-check both themes on the most-changed
  screens against the RUNNING app (lane DB, start-servers.sh); (e) e2e specs covering the touched screens pass
  (Playwright 2 workers total).
- Name-pinned guards: grep each moved file's path across the repo before moving it; update references in the same PR.
- Executor command shape: separate Write/Edit calls for file edits; no compound python in-place edits, no touch+rm
  chains, no output redirected into the change dir.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.

## Constraints

- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy etc.), not even
  to compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open
  scripts/concertino/.concertino.env either. Start servers only via start-servers.sh (exception for
  `npm run e2e:prod-build`: stop-servers.sh, then `DEV_PORT=<dev> BACKEND_PORT=<backend> scripts/e2e-backend.sh
  lane-start` with the lane DATABASE_URL, DB_USER=$USER and ANTHROPIC_API_KEY empty, then stop-servers.sh). Never
  copy env files or any tree containing one (cp -r/-a, rsync, hardlinks); to compare against base use
  `git worktree add --detach` or `git show <sha>:<path>`.
- C2: quoted heredocs only (`<<'EOF'`).
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with stop-servers.sh; delete
  test residue with buildUserDeleteSql by exact id; plain emails.
- C4: jest 3 workers, Playwright 2 workers TOTAL (never two Playwright batches at once), sbt -J-Xmx3g, nice -n 19.
- C5: Bash timeout 600000; never a background run past the tool timeout.
- C6: budget exhausted means escalate (one extra round only for a narrow, named defect).
- C7: the auditor merges only with `gh pr merge --squash --match-head-commit <sha>`, never --auto.
- C8: no prod, no release, no concertino sync, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C10: cleanup from the main checkout; local and remote branches confirmed gone; every server any sub-agent started
  stopped by exact PID; no background watcher left running.
- C11: known flakes (match on test title): hel1584:493, hel1668-phone-sheet:184 and :217 ("item 5: a touch tap leaves
  no sticky hover fill"), hel1665-home-phone-stability:437, hel1665-home-phone-stability-dark-summary-first:33 "Home
  data before the web font" (any width/theme), candidates hel1656-pull-to-refresh:340, hel1684-draft-structural:427,
  hel1668-schema-panel-copy:112, hel1791-compact-counter-stack-height:290,
  hel1582-mobile-pipeline-motion-and-states:244, hel1572-appearance-preferences:126,
  hel1575-dashboard-tabs-dot-away:117, the HEL-1582 "N fields" panel tests at 390x844 and 768, AuthoringTelemetrySpec
  "accepts 'rejected' and emits a correlated telemetry line", and a backend job hitting ci-sbt's 660 s deadline with
  no failing test. An e2e job hitting its 25-minute timeout with no failing test, or an infra failure, counts as an
  unlisted failure. An unlisted CI failure unrelated to the diff gets ONE literal `gh run rerun --job <id>`, named in
  the PR; a second parks. A refused command is never retried or worked around: park and report.
- C12: red first, replaced for this refactor by the evidence list above (stated in design.md).
- C13: all scratch and tool output in the MAIN checkout's `.concertino/scratch/HEL-1947/`, never /tmp, never inside
  the worktree. Exception: TMPDIR for git-hook runs and test-gate-in-isolation.sh is
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1947`. Anything a
  follow-up must reference goes into `.concertino/runs/HEL-1947/evidence/`. No repo tree copies in scratch (no git
  archive extracts): use `git worktree add --detach` under scratch and `git worktree remove` it when done.
- C14: lane-private DB `helio_hel1947` (JDBC form `jdbc:postgresql://localhost:5432/helio_hel1947` for the backend;
  verify what e2e/support/db.cjs accepts), DB_USER=$USER when the URL has no credentials. DATABASE_URL is exported in
  the SAME command as start-servers.sh, Playwright, every e2e cleanup step and every DB-touching jest/hook run, by
  every agent. e2e/support/db.cjs falls back to the SHARED dev DB when DATABASE_URL is unset. Drop the lane DB at
  Delivery.
- Shared Playwright MCP browser: check for an open dialog and that the page is on YOUR dev port before any UI result;
  never navigate a page on another lane's port; discard drafts before navigating away.
- Models: opus for evaluator and skeptic, sonnet for executor and auditor.
- Poll inside your own turn; never end a turn with "waiting". Emit only event kinds emit-event.sh documents.
