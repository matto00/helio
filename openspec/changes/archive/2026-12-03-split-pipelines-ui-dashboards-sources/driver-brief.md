# Driver brief (binding on every sub-agent of HEL-1967)

Treat every driver statement as a claim to verify, not a fact.

## Naming
- Never write the file-length cleanup epic's id (the HEL number the wave tickets' parent title starts with) in a PR
  title, branch name, commit message, Linear comment or committed file. PR title: "HEL-1967 Split pipelines ui,
  dashboards and sources files over 400 lines (wave 3c)" (never a copied ticket title). PR body: "Closes HEL-1967" and
  the one "Part of" line the driver specified, nothing else naming the parent. Branch:
  `task/split-pipelines-ui-dashboards-sources/HEL-1967`. Commit prefix `HEL-1967`. Change no Linear issue other than
  HEL-1967.
- `dashboardsSlice.ts` here is the split half of a tidy ticket (HEL-1673 item 2). Its other items are out of scope. The
  PR body describes that this delivers "the dashboardsSlice split a tidy ticket asked for" WITHOUT writing that
  ticket's id and without a closing keyword.

## Scope and method
- Scope: the 29 files listed in design.md (re-measured at 0af9138a6). Excluded: generated jest snapshots and JSON
  fixtures. Out of scope: files directly in `features/pipelines/ui/` (3b, done), `shared/`, `app/`, `theme/` (3d), the
  smaller feature folders and landing CSS (3e).
- Every resulting file at or under 400 lines. Structure only, behaviour- and visual-preserving. A bug found while
  splitting becomes a follow-up triage escalation to the orchestrator, never an inline fix. A test file that relies on
  state leaked across describes is regrouped verbatim (no new setup) and raised as follow-up triage.
- Reuse 3a's and 3b's confirmed method and tooling (archives under `openspec/changes/archive/2026-12-03-split-*`, the
  main checkout's parent wave's run `evidence/scratch/` directory and `.concertino/runs/HEL-1966/evidence/`; copy
  scripts into this lane's scratch before adapting; never edit the originals).
- Name pins: grep each moved file's path before moving it; update references in the same PR. Never silence a guard.
- Avoid new lint-disables where a shared helper works; name any kept in the PR body.
- Another lane (backend wave 4b, HEL-1973) runs concurrently; it touches only `backend/src/test` and
  `test-suite-weights.tsv`.

## Constraints
- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy, ...), not even to
  compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open
  `scripts/concertino/.concertino.env` either (scripts may read it). Start servers only via `start-servers.sh` (C1
  exception for `npm run e2e:prod-build` and for a keyless backend: `stop-servers.sh`, then
  `DEV_PORT=7399 BACKEND_PORT=10306 scripts/e2e-backend.sh lane-start` with the lane DATABASE_URL, DB_USER=$USER and
  ANTHROPIC_API_KEY empty, then `stop-servers.sh`). Never copy env files or any tree containing one (cp -r/-a, rsync,
  hardlinks, git archive); to compare against another commit use `git worktree add --detach <scratch-path> <sha>` (and
  `git worktree remove` it) or `git show <sha>:<path>`.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (`<<'EOF'`). File edits via separate Write/Edit calls; no compound python in-place edits, no
  touch+rm chains, no output redirected into the change dir.
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with `stop-servers.sh`; delete
  test residue with buildUserDeleteSql by exact id.
- C4: jest 3 workers, Playwright 2 workers TOTAL (never two Playwright batches at once), `nice -n 19`.
- C5: Bash timeout 600000; never a background run past the tool timeout.
- C6: budget exhausted means escalate.
- C8: no prod, no release, no `concertino sync`, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C11: known flakes (match by title): hel1584:493, hel1668-phone-sheet:184 and :217, hel1665-home-phone-stability:437,
  hel1665-home-phone-stability-dark-summary-first:33, candidates hel1656-pull-to-refresh:340, hel1684-draft-structural:427
  and "add step: Discard restores the saved pipeline with no request", hel1668-schema-panel-copy:112,
  hel1791-compact-counter-stack-height:290, hel1582-mobile-pipeline-motion-and-states:244,
  hel1572-appearance-preferences:126, hel1575-dashboard-tabs-dot-away:117, the HEL-1582 "N fields" panel tests at
  390x844 and 768, hel1656-pull-to-refresh-per-size-pull "an upward drag scrolls the page and never engages". Any other
  failure is investigated, never retried into green silently.
- C12: this is a pure refactor; design D6's base evidence, captured and committed BEFORE any source edit, replaces
  red-first. Every guard repoint is shown red once with a mutation. Commit red/probe output as `.txt`.
- C13: ALL scratch and tool output in the MAIN checkout's `/home/matt/Development/helio/.concertino/scratch/HEL-1967/`,
  never /tmp, never inside the worktree. ONE exception: TMPDIR for git-hook runs and test-gate-in-isolation.sh is
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1967`. Anything a
  follow-up must reference goes into `/home/matt/Development/helio/.concertino/runs/HEL-1967/evidence/`.
- C14: lane-private DB `helio_hel1967` (created). Backend/Flyway need the JDBC form
  `jdbc:postgresql://localhost:5432/helio_hel1967`; verify what `e2e/support/db.cjs` accepts before reusing it there.
  Export DATABASE_URL (and DB_USER=$USER) in the SAME command as `start-servers.sh`, every Playwright run, every e2e
  cleanup step and every jest/commit-hook run that touches a DB. `e2e/support/db.cjs` silently falls back to the SHARED
  dev DB when DATABASE_URL is unset.
- Shared Playwright MCP browser: other lanes may use it. Before any UI result check for an open dialog and that the
  page is on YOUR dev port (7399); check the current URL BEFORE navigating; never navigate a page on another lane's
  port; discard drafts before navigating away. Prefer a scratch Playwright script over the MCP browser.
- e2e and the model key: insight/ask specs expect a keyless backend; restart keyless (C1 exception) before judging them.
- Follow-ups: raise a follow-up triage escalation to the orchestrator; never file tickets.
- Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR; lint and scan findings this PR causes
  are fixed in it.
- If any command is refused by the permission system, do not retry or work around it: stop and report.
