## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env, which scripts may read but agents must not open/print); never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy a directory tree containing an env file.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest at most 3 workers, nice -n 19; Playwright 2 workers total; sbt -J-Xmx3g.
- [C5] Bash timeout 600000; never a background run past the tool timeout.
- [C12] Red first with mutations; commit the red run as .txt before implementation code (if the hook refuses, keep the .txt as evidence and say so).
- [C13] All scratch/tool output in the MAIN checkout's .concertino/scratch/HEL-1935/ (never /tmp, never inside the worktree); TMPDIR for git-hook runs and test-gate-in-isolation.sh = /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1935.
- [C14] If anything touches a DB, use the lane-private DB helio_hel1935 (jdbc:postgresql://localhost:5432/helio_hel1935) exported in the same command; this change is helio-mcp-only and should need no DB or servers.
- [C15] Touch only helio-mcp/src/config.ts, helio-mcp/src/config.test.ts, helio-mcp/src/httpConfig.test.ts (plus this change dir); never helioApi.ts, types, tools, httpClient.ts (sibling lanes HEL-547/HEL-1932); add no occurrence of the word "credential" under helio-mcp/src.
- [C16] helio-mcp jest runs from the repo root (`nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/...`); run `cd frontend && nice -n 19 npm ci` in the worktree before any jest run.

## 1. Probes and red first

- [x] 1.1 Run node probes on unchanged config.ts for every form in design.md Decision 2 (and the three ticket forms): record `new URL(v).href`, `username`, and whether `loadConfig` accepts it today. Save the output as `probes.txt` in the change directory. If any probe contradicts design.md Decision 2, stop and report.
- [x] 1.2 Add to `USERINFO_CASES` in `helio-mcp/src/config.test.ts` and `helio-mcp/src/httpConfig.test.ts`: `"https:/\t/@h"`, `"https:\t//@h"`, `"https:/\n/@h"`, plus the reachable Decision 2 forms (a CR/CRLF form, a backslash-plus-tab form, one leading-C0 and one trailing-C0 form, using `\u0001` since both loaders JS-trim first and a space/tab would never reach the parser; label those two GUARD, as they already pass on main). Run both full spec files on unchanged config.ts; confirm the tab/newline/CR cases fail (red) and the already-refused ones pass; commit the run output as `red-run.txt` in the change directory before any implementation edit.

## 2. Implementation

- [x] 2.1 In `validateApiBaseUrl`, strip `[\t\n\r]` from the (trimmed) raw value before `rawAuthority`, per design.md Decision 1; update the doc comments. Verify: the 1.2 tests go green; all existing config/httpConfig tests stay green (including `https://h/a@b`).
- [x] 2.2 Mutations (record outcomes in `mutations.txt`, do not commit mutants): (a) remove the strip -> tab/newline/CR cases red; (b) strip only `\t` -> the `\n`/`\r` cases red.

## 3. Gates

- [x] 3.1 Run the full helio-mcp jest suite from the repo root, helio-mcp typecheck and lint as the pre-commit hook does; confirm `git diff` of helio-mcp/src adds no "credential". Commit.
