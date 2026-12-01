## 1. Red first

- [x] 1.1 Add a spec file under `helio-mcp/src/` that drives `HelioApi.runPipeline` (dry and real) and `HelioApi.createCsvDataSource({content})` against a real local `node:http` server that never answers, with an injected `startTimer` double recording the requested duration (no real waiting); assert 120 000 ms at the default config, 200 000 ms with `requestTimeoutSeconds: 200`, and a `HelioTimeoutError` naming 120 when the timer fires
- [x] 1.2 Add regression cases: a plain read (e.g. the pipeline summary GET), `uploadImage`, and `createCsvDataSource({sourceUrl})` record the configured default (30 000 ms)
- [x] 1.3 Run the new spec file on the unchanged tree, save the failing output as `.txt` red evidence and commit it before any implementation change (if the hook refuses, keep it and say so in the PR)

## 2. Implementation

- [x] 2.1 `postMultipart(path, form, options?: HelioRequestOptions)` forwards `options` to `dispatch`
- [x] 2.2 Rename `MODEL_ROUTE_TIMEOUT_SECONDS` to `LONG_REQUEST_TIMEOUT_SECONDS` (value 120) with every reference updated; doc comment lists the four call sites
- [x] 2.3 `runPipeline`'s run POST passes `minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS` (the follow-up summary GET does not)
- [x] 2.4 `createCsvDataSource`'s multipart branch passes the floor; the `sourceUrl` branch and `uploadImage` do not

## 3. Proof

- [x] 3.1 New spec file green; full helio-mcp jest suite, lint, typecheck green
- [x] 3.2 Mutations recorded: drop the floor from `runPipeline` -> red; drop it from the CSV branch -> red; apply the floor to every `postMultipart` -> the `uploadImage` regression red; restore each
- [x] 3.3 No new occurrence of the word "credential" under `helio-mcp/src`

## 4. Documentation

- [x] 4.1 README "Request timeouts" section: per-call table (tool and route -> timeout), `HELIO_API_TIMEOUT_SECONDS` and the max() combine rule, 429 sleeps excluded, server may finish work after a client timeout (run still writes rows; upload may still create the source, check before retrying), MCP client's own timeout may be shorter
- [x] 4.2 The two existing env-var rows point at that section
- [x] 4.3 Tool names in the table verified against `src/tools/*.ts` registrations

## Standing Constraints

## Lane constraints (driver brief, binding on every agent)

- Never read, cat, grep, source or print any .env file (not even scripts/concertino/.concertino.env); no env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never copy env-containing directories.
- Quoted heredocs only (<<'EOF').
- No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- jest at most 3 workers, nice -n 19; Bash timeout 600000.
- Red first with mutations, committed as .txt before implementation code.
- All scratch/tool output in /home/matt/Development/helio/.concertino/scratch/HEL-1912/ (never /tmp, never the worktree); TMPDIR for git-hook runs and test-gate-in-isolation.sh only: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1912.
- Do not split httpClient.ts; do not touch config.ts/httpConfig.ts or infra/deploy-*.sh; no MCP deploy, no prod, no release, no concertino sync.
- Add no occurrence of the word "credential" under helio-mcp/src.
- If any command is refused by the permission system, park and report; never work around it.
- Driver statements are claims: verify against the repo.
