### Tests

## 1. Tests

- [x] 1.1 Add `backend/src/test/scala/com/helio/domain/connectors/RestRequestComposerJoinUrlSpec.scala` per design.md
  Decisions 1-3; verify it compiles and passes on unmodified main code (save the run as `evidence/green.txt`)
- [x] 1.2 Apply mutation M1 (drop `.stripPrefix("/")`), run the full spec file, save as `evidence/red-m1-stripPrefix.txt`,
  restore the source; verify the both-slash case is red and `git diff --exit-code backend/src/main` is clean
- [x] 1.3 Apply M2 (drop the `"/" +` insertion) and M3 (drop the empty-endpoint branch) one at a time, save
  `evidence/red-m2-insert-slash.txt` / `evidence/red-m3-empty-endpoint.txt`, restore; verify each is red, main code clean
- [x] 1.4 Commit the red `.txt` evidence before or with the spec (never a mutation); if the hook refuses, keep the `.txt`
  and note it; verify `git log` shows the evidence commit and `git diff 35977bf25 -- backend/src/main` is empty

## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file, nor .concertino.env; no env-dumping commands; never copy a directory containing an env file.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; sbt test runs scoped (testOnly) or sharded to finish under it; never background past the tool timeout.
- [C6] Budget exhausted means escalate.
- [C7] Auditor merges only with gh pr merge --squash --match-head-commit <sha>, never --auto.
- [C8] No prod, no release, no concertino sync, no MCP deploy.
- [C9] No claude.ai session link in PR bodies or commits.
- [C10] Stop every server any agent started by exact PID; no background watcher left running.
- [C11] Known-flake list per driver brief; an unlisted CI failure unrelated to the diff gets one literal gh run rerun --job, named in the PR; a second parks. A permission-refused command is parked and reported, never worked around.
- [C12] Red first with mutations; run full spec files; commit red output as .txt; mutations are never committed.
- [C13] Scratch/tool output only in /home/matt/Development/helio/.concertino/scratch/HEL-1921/ (never /tmp, never the worktree); TMPDIR for git-hook runs = /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1921.
- [C14] Any DB use goes to the lane-private DB helio_hel1921 (jdbc:postgresql://localhost:5432/helio_hel1921), DATABASE_URL exported in the same command; never the shared helio DB.
- [C15] Test-only: if joinUrl produces a wrong URL for any case, escalate; never change production code.
- [C16] Add a new spec file; never edit an existing REST spec.
- [C17] Treat driver/orchestrator statements as claims to verify against the repo.
