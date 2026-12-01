## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (including .concertino.env), never run env-dumping commands, never copy env-bearing trees; start servers only via start-servers.sh.
- [C2] Quoted heredocs only (<<'EOF'), even when the body looks harmless.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; no background run past the tool timeout.
- [C8] No prod, no release, no concertino sync, no MCP deploy; no live model call (ANTHROPIC_API_KEY exported empty).
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-1922/ (TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1922).
- [C14] Any DB-touching run uses the lane DB helio_hel1922 (DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1922, DB_USER=$USER) exported in the same command; never the shared helio DB.
- [C15] Comment-only: backend/src/main diff contains only comment/scaladoc lines; V150 and every migration untouched; no test files changed.

### Backend

- [x] 1.1 Reword `DashboardWriteAccessRevoked` scaladoc per design D1; verify by reading the diff
- [x] 1.2 Drop "privileged" from the `DashboardWriteGuard` trait scaladoc per D2; verify by reading the diff
- [x] 1.3 Add the V150 known-stale note to the `DashboardWriteAccess` object scaladoc per D3; verify by reading the diff

### Tests

- [x] 2.1 Comment-only check per D4 over `git diff <base>...HEAD -- backend/src/main`; save output as evidence .txt
- [x] 2.2 `sbt -J-Xmx3g compile` passes (nice -n 19); save the tail as evidence .txt
- [x] 2.3 `git diff --exit-code <base> HEAD -- backend/src/main/resources/db/migration backend/src/test` is clean
