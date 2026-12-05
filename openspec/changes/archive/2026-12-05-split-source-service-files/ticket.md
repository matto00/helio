# HEL-1985: Wave 5d: split backend main files over 400 lines in services/sources

## Description

Sub-wave 5d, the last sub-wave of wave 5 (backend main files) of the file-length cleanup backlog. Owner ruling
2026-12-04: four sub-waves by area, one PR each (5a persistence, 5b api/protocols/model, 5c engine/services, 5d
services/sources last).

Split the 3 source-service files under `backend/src/main` that are over the ~400-line limit, with no behaviour change:
`services/sources/DataSourceService.scala` 1531, `SourceService.scala` 505, `ContentSourceSupport.scala` 438
(re-measured at 1c0faea99, after HEL-1961 changed SourceService.scala). The wave's acceptance criteria apply.

Agent notes: the file list is the 5d group in the wave's run evidence
(`.concertino/runs/HEL-1949/evidence/pending-escalation.md`, `premise-validation.md`). Never write the file-length
cleanup epic's id (the parent of the wave ticket) in a PR title, body, branch, commit or Linear comment; name the
branch with this ticket's id.

## Acceptance Criteria

- Each of the three files is at or under ~400 lines, and every file this PR creates or grows is at or under ~400 lines.
- Structure only: routes, JSON formats, SQL text, Slick queries, migrations, error/refusal message text, the
  ExecutionContext/Materializer/ActorSystem each Future runs on, logger identity/count, object/class initialization
  order, and public signatures are identical in effect.
- Call sites do not change, or every importer is updated in the same PR (test files touched only for imports stay at or
  under 400 lines).
- Proof: `sbt testFull` in shards before and after with the same test count, names and outcomes; Scala quality check;
  schema-drift check; an e2e smoke covering sources flows.
- A defect found while splitting becomes a follow-up triage item, not a fix.
- The PR closes HEL-1985 by keyword. It also closes the wave ticket HEL-1949 by keyword ONLY IF, at the PR's final
  head after merging main, no tracked `backend/src/main` Scala file is over 400 lines (requires 5c HEL-1984 merged);
  otherwise the PR body says HEL-1949 closes after 5c and the driver closes it.

## Driver constraints (binding; restate to every sub-agent)

- Out of scope / do not touch: 5c (HEL-1984) files (InProcessPipelineEngine, PipelineProposalService,
  WorkspaceContext*, PipelineRunExecutor, PipelineService, DashboardAuthoringService, PipelineRunSucceededWrites,
  InsightRenderService), `domain/connectors/**` and `domain/engine/**` (HEL-1963 running in parallel). If HEL-1963 or
  anything else changes one of the three files on main, re-split from main's version.
- Stale comment pointers left by 5b in ConnectorRegistry.scala, SqlConnectorDriver.scala, DataSource.scala and
  ConnectorRegistrySpec.scala (pointing at DataSourceProtocol.scala) are NOT fixed here; mention them in the PR body.
- Merge origin/main into the branch BEFORE the final gate; keep both sides' rows if
  `backend/project/test-suite-weights.tsv` conflicts.
- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy etc.), not even to
  compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open
  scripts/concertino/.concertino.env either. Start servers only via scripts/concertino/start-servers.sh (exception for
  `npm run e2e:prod-build`: stop-servers.sh, then `DEV_PORT=<dev> BACKEND_PORT=<backend> scripts/e2e-backend.sh
  lane-start` with the lane DATABASE_URL, DB_USER=$USER and ANTHROPIC_API_KEY empty, then stop-servers.sh). Never copy
  env files or any tree containing one (no cp -r/cp -a/rsync/hardlink of scripts/concertino/, a worktree, or the repo);
  to compare against another commit use `git worktree add --detach <main-checkout>/.concertino/scratch/HEL-1985/<name>
  <sha>` and `git worktree remove` it when done, or `git show <sha>:<path>`. Never git archive into scratch.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (<<'EOF').
- C3: no pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue with
  buildUserDeleteSql by exact id.
- C4: jest 3 workers, Playwright 2 workers TOTAL, sbt -J-Xmx3g, nice -n 19.
- C5: Bash timeout 600000; `sbt testFull` in shards small enough to finish under the timeout; never a background run
  past the tool timeout.
- C11: known flakes are listed in the driver brief (match on test title); an unlisted CI failure unrelated to the diff
  gets ONE `gh run rerun --job <id>`, named in the PR. If any command is refused by the permission system, do not retry
  or work around it: stop and report.
- C12: red first for the proof tooling (mutated copy goes red), commit red output as .txt.
- C13: ALL scratch and tool output in the MAIN checkout's `.concertino/scratch/HEL-1985/` (never /tmp, never inside
  the worktree). Exception: TMPDIR for git-hook runs and test-gate-in-isolation.sh is
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1985`.
- C14: lane-private DB `helio_hel1985` (exists). Backend/Flyway/sbt use
  `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1985` with `DB_USER=$USER`, exported in the SAME command as
  start-servers.sh / sbt / Playwright / any DB-touching jest or commit-hook run; verify what e2e/support/db.cjs accepts
  before reusing that value there (it silently falls back to the shared dev DB when DATABASE_URL is unset).
- Shared Playwright MCP browser: check for an open dialog and that the page is on this lane's dev port before any UI
  result; never navigate a page on another lane's port.
- Executor command shape: separate Write/Edit calls for file edits; no compound python in-place edits, no touch+rm
  chains, no output redirected into the change dir. Generator scripts may live in scratch and write the new .scala files.
- Follow-ups: raise a follow-up triage escalation via the orchestrator rather than filing tickets.
- Fix-in-PR: any file this PR creates or grows past ~400 lines is split in this PR.
