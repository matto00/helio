# Driver brief for HEL-1945 (verbatim constraints, binding on every sub-agent)

Treat every driver statement as a claim to verify, not a fact.

- Scope: helio-mcp only. Structure-only, behaviour-preserving refactor. A bug found while splitting becomes a
  follow-up triage escalation, never an inline fix.
- Re-measure at base: `git ls-files 'helio-mcp/*.ts' | xargs wc -l`. Record before/after counts per file in the PR.
- Tool surface byte-identical: names, descriptions, input schemas. Prove mechanically (dump at base and head, diff
  must be empty). Golden files unchanged.
- Test files over the limit split along describe blocks; total test count identical before/after.
- Watch module-level state (singletons, caches, jest.mock module paths). A jest.mock path that no longer matches the
  module is a silent no-op.
- "Red first" (C12) does not apply in its usual form to a pure refactor; evidence is (a) empty tool-surface diff,
  (b) identical test totals, (c) full helio-mcp jest suite from the repo root, typecheck and lint green,
  (d) CredentialSurfaceEnumerationSpec passing with no new "credential" string under helio-mcp/src.
- No backend, frontend or schema change expected; if one seems needed, escalate.
- Do not close HEL-1944. Close only HEL-1945. MCP deploy belongs to the owner.
- Every resulting helio-mcp file must end at or under ~400 lines.

## Constraints

- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy etc.), not even
  to compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Exception:
  scripts/concertino/.concertino.env which scripts may read but never print; agents must not open it either. Start
  servers only via start-servers.sh. Never copy env files around: never cp -r/rsync/hardlink scripts/concertino/, a
  worktree, or any directory containing an env file; to compare against main use `git worktree add` +
  setup-worktree.sh or `git checkout <sha> -- <paths>`.
- Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- C2: quoted heredocs only (<<'EOF'), even when the body looks harmless.
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with stop-servers.sh.
- C4: jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- C5: Bash timeout 600000; sbt testFull in shards small enough to finish under the timeout; never a background run
  past the tool timeout.
- C6: budget exhausted means escalate (one extra round only for a narrow, named defect).
- C7: the auditor merges only with `gh pr merge --squash --match-head-commit <sha>`, never --auto.
- C8: no prod, no release, no concertino sync, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C10: cleanup from the main checkout; confirm local and remote branches gone; stop every server any sub-agent
  started by exact PID; leave no background watcher running.
- C11: known-flake list (see orchestrator); an unlisted CI failure unrelated to the diff gets ONE literal
  `gh run rerun --job <id>`, named in the PR; a second parks. If any command is refused by the permission system, do
  not retry or work around it: park and report.
- C12: red first, with mutations; run full spec files; commit red output as .txt (see the refactor reading above).
- C13: ALL scratch and tool output in the MAIN checkout's `/home/matt/Development/helio/.concertino/scratch/HEL-1945/`
  — never /tmp, never inside the worktree. Exception: TMPDIR for git-hook runs and test-gate-in-isolation.sh is
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1945`.
  Anything a follow-up must reference goes in `/home/matt/Development/helio/.concertino/runs/HEL-1945/evidence/`.
- C14: lane-private DB `helio_hel1945` (JDBC form `jdbc:postgresql://localhost:5432/helio_hel1945`) for any run that
  touches a DB; export DATABASE_URL in the SAME command as start-servers.sh; drop it at Delivery. This change is not
  expected to need a DB or servers at all (helio-mcp jest is hermetic) — do not start servers unless a gate demands it.
- Follow-ups: raise a follow-up triage escalation rather than filing tickets yourself.
- Fix-in-PR: a file this PR creates or grows past ~400 lines is split in this PR.
- Models: opus for evaluator and skeptic, sonnet for executor and auditor.
- Never end a turn with "waiting"; keep polling loops under the Bash timeout.
