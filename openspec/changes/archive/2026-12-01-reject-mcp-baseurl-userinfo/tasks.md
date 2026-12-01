## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env, which scripts may read but agents must not open/print); never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy a directory tree containing an env file.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest at most 3 workers, nice -n 19; Playwright 2 workers total; sbt -J-Xmx3g.
- [C5] Bash timeout 600000; never a background run past the tool timeout.
- [C12] Red first with mutations; commit the red run as .txt before implementation code (if the hook refuses, keep the .txt as evidence and say so).
- [C13] All scratch/tool output in the MAIN checkout's .concertino/scratch/HEL-1917/ (never /tmp, never inside the worktree); TMPDIR for git-hook runs and test-gate-in-isolation.sh = /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1917.
- [C14] If anything touches a DB, use the lane-private DB helio_hel1917 (jdbc:postgresql://localhost:5432/helio_hel1917) exported in the same command; this change is helio-mcp-only and should need no DB or servers.
- [C15] Do not touch helio-mcp/src/httpClient.ts; README edits limited to the configuration section(s); add no occurrence of the word "credential" under helio-mcp/src.
- [C16] helio-mcp jest runs from the repo root (`nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/...`); run `cd frontend && nice -n 19 npm ci` in the worktree before any jest run.

## 1. Red first

- [x] 1.1 Add tests to `helio-mcp/src/config.test.ts` (stdio `loadConfig`) and `helio-mcp/src/httpConfig.test.ts` (HTTP `loadHttpConfig`) asserting rejection naming `HELIO_API_BASE_URL` for: `https://ops@h`, `https://ops:pw@h`, `https://ops:p%40ss@h`, `https://:pw@h`, `https://@h`, `https://:@h`, `http:@h`, `HTTPS://@h`, `https:///ops:pw@h`; and that each thrown message contains none of the username, the password (raw and `%40`-encoded and decoded forms); choose needles that cannot occur in the fixed message (e.g. not `ss` or `p`, which appear in "password"). Add a guard that `https://h/a@b` still loads. Run the full spec files on unchanged `config.ts`; verify the new rejection cases fail (red) and commit the run output as `.txt` under the change directory before any implementation edit.

## 2. Implementation

- [x] 2.1 In `validateApiBaseUrl` (`helio-mcp/src/config.ts`), reject userinfo per design.md Decisions 1-3; update its doc comment. Verify: the 1.1 tests go green; existing config/httpConfig tests stay green.
- [x] 2.2 Mutation checks (record outcomes, do not commit mutants): (a) interpolate the raw value into the message → the no-echo tests go red; (b) drop the raw-authority `@` check → the empty-userinfo cases go red; (c) drop the parsed username/password check while keeping the raw check → state honestly whether any test goes red (if none, label that condition as belt-and-braces in the PR rather than claim coverage).
- [x] 2.3 Adapt `helio-mcp/src/userinfoStartupLine.test.ts` per design.md Decision 4. Verify the file passes and that its userinfo cases fail if the rule is removed.

## 3. Docs and gates

- [x] 3.1 Update `helio-mcp/README.md` configuration section(s): state the `HELIO_API_BASE_URL` rule (absolute http(s), no query/fragment, no userinfo — not even an empty `@` — or the server refuses to start) in a sentence BELOW each table, or within the existing Notes column width, so Prettier does not re-pad the table (HEL-1912 edits the `HELIO_API_TIMEOUT_SECONDS` row). Verify by reading the diff: no existing table row changes padding.
- [x] 3.2 Run the full helio-mcp jest suite from the repo root, helio-mcp typecheck and lint as the pre-commit hook does; `grep -rni credential` on the diff of helio-mcp/src shows no new occurrence. Commit.
