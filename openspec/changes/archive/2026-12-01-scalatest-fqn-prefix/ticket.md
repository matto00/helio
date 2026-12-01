# HEL-1896: Scala quality check misses inline org.scalatest names

## Description

origin_kind: followup
origin_ticket: HEL-1882

The commit hook's Scala code-quality check fails on inline fully qualified names, which CONTRIBUTING.md forbids. Its list of name prefixes has no `org.scalatest.`, so an inline `org.scalatest.…` name in a test passes the hook.

Add the prefix and prove it with a planted inline name: the check must fail with it and pass once it is removed.

Found during HEL-1882 and checked against main at 07bdb7e56.

## Acceptance Criteria

- `npm run check:scala-quality` fails on a non-exempt inline `org.scalatest.<Name>` reference in `backend/src/main/scala` or `backend/src/test/scala`, and passes once it is removed. Proved with a planted inline name: both runs recorded (red committed as `.txt` before the implementation, per C12).
- The selftest (`scripts/check-scala-quality.selftest.mjs`) carries a red case for `org.scalatest.` (and an exemption case: an `import org.scalatest...` line stays green), so removing the prefix again makes `npm run check:scala-quality` exit non-zero.
- The second copy, `backend/scripts/check-scala-quality.mjs`, is either fixed or proved unused (stated in the PR). It is NOT deleted in this change (deletion is scope; would need escalation).
- Every existing inline `org.scalatest.` name in the tree is fixed in the same change (premise check found exactly one: `backend/src/test/scala/com/helio/services/insights/InsightRenderServiceSpec.scala:34`, `with org.scalatest.BeforeAndAfterEach`), so the check is clean on the branch.

## Agent notes

- There are two copies of the check: `scripts/check-scala-quality.mjs` and `backend/scripts/check-scala-quality.mjs`. Both need the prefix, or confirm that one is unused.
- Scan the current tree for existing inline `org.scalatest.` names once the prefix is added. Any hits must be fixed in the same change, or the hook breaks for everyone. More than ~30 files of hits -> escalate before mass-editing.
- No migration. In-flight sibling lanes HEL-1894 (frontend PipelineDraftNotices) and HEL-1902 (RestPaginatedRunSpec): do not touch their files.

## Driver constraints (binding on every role; restated verbatim in each spawn prompt)

- C1: NEVER read/cat/grep/source/print any .env file (backend/.env, frontend/.env, infra/.env.deploy etc.), not even to compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ). Do not open scripts/concertino/.concertino.env either (scripts may read it). Start servers only via start-servers.sh. Never copy env files or directories containing them (cp -a/-r, rsync, hardlinks).
- C2: quoted heredocs only (<<'EOF').
- C3: no pkill/pgrep/killall (not even read-only pgrep); exact PIDs only; stop servers with stop-servers.sh.
- C4: jest 3 workers, Playwright 2 workers TOTAL, sbt -J-Xmx3g, nice -n 19. Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest/e2e run.
- C5: Bash timeout 600000; sbt testFull in small shards that finish under the timeout; never a background run past the tool timeout.
- C6: budget exhausted means escalate.
- C7: the auditor merges only with `gh pr merge --squash --match-head-commit <sha>`, never --auto.
- C8: no prod, no release, no concertino sync, no MCP deploy.
- C9: no claude.ai session link in PR bodies or commits.
- C10: stop every server you started by exact PID; leave no background watcher running.
- C11: known CI flakes list held by the orchestrator; an unlisted unrelated CI failure gets one literal `gh run rerun --job <id>`, named in the PR; a second parks. If any command is refused by the permission system, do not retry or work around it: stop and report.
- C12: red first, with mutations; run full spec files. Record and COMMIT the red run (as .txt, `*.log` is gitignored) before writing implementation code. If the pre-commit hook refuses a red commit, keep the red run as .txt evidence and say so.
- C13: ALL scratch and tool output in the MAIN checkout's `/home/matt/Development/helio/.concertino/scratch/HEL-1896/` — never /tmp, never inside the worktree (committed evidence .txt under the change dir is the exception). For git-hook runs and test-gate-in-isolation.sh only, set TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1896.
- C14: any DB-touching run (servers, jest/commit hook touching a DB, Playwright, sbt) uses the lane-private DB: DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1896 with DB_USER=$USER, exported in the SAME command; ANTHROPIC_API_KEY exported empty. (This ticket should need no DB at all except the sbt run of the edited spec.)
- Driver statements are claims: verify against the repo before acting.
