## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file; no env-dumping commands; `.concertino.env` only read by scripts, never opened by agents; never copy dirs containing env files.
- [C2] Quoted heredocs only (`<<'EOF'`); no pkill/pgrep/killall, exact PIDs only; stop servers with stop-servers.sh.
- [C3] jest 3 workers, Playwright 2 total; sbt `-J-Xmx3g`, `nice -n 19`; Bash timeout 600000; sbt shards small enough to finish inside it.
- [C4] Lane-private DB `helio_hel1919` (`jdbc:postgresql://localhost:5432/helio_hel1919`, DB_USER=$USER) for any DB-touching run; exported in the same command as start-servers.sh; ANTHROPIC_API_KEY exported empty; no live model call.
- [C5] Red first with mutations; never commit a mutation; red/mutation output committed as `.txt` in the change dir.
- [C6] Scratch only in the main checkout's `.concertino/scratch/HEL-1919/`; TMPDIR for hooks only: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1919.
- [C7] Do not touch `InsightRefreshGrantRecheckSpec` or RLS harness grants; no prod, release, concertino sync or MCP deploy.
- [C8] If a command is refused by the permission system, stop and report; never work around it.

### Tests

- [x] 1.1 Record baseline: run `InsightRenderServiceSpec`, `InsightRendererSpec`, `AskDataServiceSpec`; save per-file counts and full test names as `.txt`
- [x] 1.2 InsightRendererSpec: add the D1 note/data-block helper and exact-note + unchanged-data-block assertions replacing :75-76
- [x] 1.3 AskDataServiceSpec: add the D2 reason-bullet helper and exact reason-list assertion replacing :254
- [x] 1.4 Mutations per D6 for 1.2 and 1.3: old green, new red, recorded as `.txt`, reverted; then both specs green unmodified
- [x] 1.5 Split InsightRenderServiceSpec per D4 into files each under ~250 lines with a shared base trait; delete the original
- [x] 1.6 No-test-lost proof per D5: counts + sorted names before/after equal, body-identity script output, both `.txt`
- [x] 1.7 Run the insights + ask test shards and configured backend-test gate and `check:scala-quality` green; commit
