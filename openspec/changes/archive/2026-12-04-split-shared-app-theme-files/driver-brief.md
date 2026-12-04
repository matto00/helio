# Driver brief (binding on every sub-agent of HEL-1968)

Treat every driver statement as a claim to verify, not a fact.

## Naming
- Never write the file-length cleanup epic's id (the HEL number the wave tickets' parent title starts with) in a PR
  title, PR body (except the one "Part of" line the orchestrator writes), branch name, commit message, Linear comment
  or committed file. Linear's GitHub integration closes a referenced issue on merge, and closing that epic cascades to
  every open wave. PR title: "HEL-1968 Split shared, app and theme files over 400 lines (wave 3d)". Branch:
  `task/split-shared-app-theme-files/HEL-1968`. Commit prefix `HEL-1968`. Change no Linear issue other than HEL-1968.
- HEL-787 (`MobileNavSheet.tsx`) is folded in. Report it to the orchestrator; never close it.

## Scope and method
- Scope: the 20 files in design.md (re-measured at 8774fe15e). Excluded: generated jest snapshots and JSON fixtures.
  Out of scope: every other folder (3e includes `landing/landing.css`).
- Every resulting file at or under 400 lines. Structure only, behaviour- and visual-preserving. A bug found while
  splitting becomes a follow-up triage escalation to the orchestrator, never an inline fix. A test file that relies on
  state leaked across describes is regrouped verbatim (no new setup) and raised as follow-up triage.
- HEL-787's suggested seams (drag gesture hook, focus-trap hook, create-session lifecycle hook) are candidates, not
  instructions. `PanelCreationModal.tsx`'s hand-rolled duplicate focus trap is NOT in scope (raise as follow-up triage
  if confirmed). The gesture / focus trap / session flag interlock caused two defects in HEL-773: keep ordering and
  shared state exactly, and prove it.
- Reuse the confirmed method of 3a/3b/3c (archives `openspec/changes/archive/2026-12-03-split-frontend-src-files`,
  `-split-pipelines-state-files`, `-split-pipelines-ui-dashboards-sources`; proof scripts in the main checkout's
  `.concertino/runs/HEL-1966/evidence/scratch/`, `.concertino/runs/HEL-1967/evidence/` and the parent wave's run
  `evidence/scratch/`; helper `frontend/src/test/readCssWithImports.ts`). Copy scripts into this lane's scratch before
  adapting; never edit the originals.
- 3c lessons: (1) jest and DOM probes render WITHOUT StrictMode; 3c's K3 move put a render-time counter in a child and
  broke a stagger under StrictMode. Audit every split component for render-time side effects and prove each under
  StrictMode. (2) Select e2e specs by spec body AND `e2e/support/` helpers that reference touched
  components/selectors/stylesheets, never by filename. (3) DOM-capture probes register before anything imports
  `@testing-library/react` and assert captures are non-empty. (4) Create files with Write/Edit only (no sed range
  extraction, no cat redirects).
- Name pins: grep each moved file's path before moving it (including template-built paths, e.g. elevationTokenGuard
  builds DashboardList part paths from a template); update references in the same PR. Never silence a guard. Avoid new
  lint-disables; name any kept.
- Other lanes running: backend test wave 4c (HEL-1974, backend/src/test + test-suite-weights.tsv) and HEL-1961 (backend
  REST read limits, infra memory flag, CLAUDE.md "Per-source read limits"). Neither touches frontend/.

## Constraints
- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy, ...), not even to
  compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open
  `scripts/concertino/.concertino.env` either (scripts may read it, never print it). Start servers only via
  `start-servers.sh` (C1 exception for `npm run e2e:prod-build` and for a keyless backend: `stop-servers.sh`, then
  `DEV_PORT=7400 BACKEND_PORT=10307 scripts/e2e-backend.sh lane-start` with the lane DATABASE_URL, DB_USER=$USER and
  ANTHROPIC_API_KEY empty, then `stop-servers.sh`). Never copy env files or any tree containing one (cp -r/-a, rsync,
  hardlinks, git archive); to compare against another commit use `git worktree add --detach <scratch-path> <sha>` (and
  `git worktree remove` it) or `git show <sha>:<path>`.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (`<<'EOF'`). File edits via separate Write/Edit calls; no compound python in-place edits, no
  touch+rm chains, no output redirected into the change dir.
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with `stop-servers.sh`; delete
  test residue with buildUserDeleteSql by exact id; plain emails.
- C4: jest 3 workers, Playwright 2 workers TOTAL (never two Playwright batches at once), `nice -n 19`.
- C5: Bash timeout 600000; never a background run past the tool timeout.
- C6: budget exhausted means escalate (one extra round only for a narrow, named defect).
- C8: no prod, no release, no `concertino sync`, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C11: known flakes (match by title): hel1584:493, hel1668-phone-sheet:184 and :217 ("item 5: a touch tap leaves no
  sticky hover fill"), hel1665-home-phone-stability:437, hel1665-home-phone-stability-dark-summary-first:33 "Home data
  before the web font" at any width/theme, candidates hel1656-pull-to-refresh:340, hel1684-draft-structural:427 and
  "add step: Discard restores the saved pipeline with no request", hel1668-schema-panel-copy:112,
  hel1791-compact-counter-stack-height:290, hel1582-mobile-pipeline-motion-and-states:244,
  hel1572-appearance-preferences:126, hel1575-dashboard-tabs-dot-away:117, the HEL-1582 "N fields" panel tests at
  390x844 and 768, hel1656-pull-to-refresh-per-size-pull "an upward drag scrolls the page and never engages". Any other
  failure is investigated, never retried into green silently. If any command is refused by the permission system, do
  not retry or work around it: stop and report.
- C12: this is a pure refactor; design D6's base evidence, captured and committed BEFORE any source edit, replaces
  red-first. Every guard repoint is shown red once with a mutation. Commit red/probe output as `.txt`.
- C13: ALL scratch and tool output in the MAIN checkout's `/home/matt/Development/helio/.concertino/scratch/HEL-1968/`,
  never /tmp, never inside the worktree; prefer Grep/Glob/Read over shell redirects. ONE exception: TMPDIR for
  git-hook runs and test-gate-in-isolation.sh is
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1968`. Anything a
  follow-up must reference goes into `/home/matt/Development/helio/.concertino/runs/HEL-1968/evidence/`. Never copy
  whole repo trees into scratch.
- C14: lane-private DB `helio_hel1968` (created). Backend/Flyway need the JDBC form
  `jdbc:postgresql://localhost:5432/helio_hel1968`; verify what `e2e/support/db.cjs` accepts before reusing it there.
  Export DATABASE_URL (and DB_USER=$USER) in the SAME command as `start-servers.sh`, every Playwright run, every e2e
  cleanup step and every jest/commit-hook run that touches a DB. `e2e/support/db.cjs` silently falls back to the SHARED
  dev DB when DATABASE_URL is unset. Lane ports: dev 7400, backend 10307.
- Shared Playwright MCP browser: other lanes may use it. Before any UI result check for an open dialog and that the
  page is on YOUR dev port (7400); never navigate a page on another lane's port; discard drafts before navigating away.
  Prefer a scratch Playwright script over the MCP browser.
- e2e and the model key: insight/ask specs expect a keyless backend; restart keyless (C1 exception) before judging them.
- Follow-ups: raise a follow-up triage escalation to the orchestrator; never file tickets. Emit only event kinds
  emit-event.sh documents.
- Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR; lint and scan findings this PR causes
  are fixed in it.
- Leave no server or background watcher running when you hand back.
