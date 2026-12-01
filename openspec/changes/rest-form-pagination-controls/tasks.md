## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env); no env-dumping commands; never copy env-bearing trees; start servers only via start-servers.sh.
- [C2] Quoted heredocs only (<<'EOF'), or Write/Edit.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete residue by exact id.
- [C4] nice -n 19; jest 3 workers; Playwright 2 workers total, one batch at a time; sbt -J-Xmx3g; run `cd frontend && nice -n 19 npm ci` before any jest/e2e.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it; never a background run past the timeout.
- [C6] Red first with mutations; run full spec files; commit the red run (as .txt) before implementation code.
- [C7] Scratch/tool output only in the MAIN checkout's .concertino/scratch/HEL-1899/ (TMPDIR exception for hook runs: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1899).
- [C8] Lane DB only: DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1899 (verify e2e/support/db.cjs's accepted form), DB_USER=$USER, exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hook runs; ANTHROPIC_API_KEY exported empty.
- [C9] Scope: add-source (create) form only; no backend behaviour change, no migration; test-only backend files allowed; never touch DataSourceService.scala (HEL-1898) or helio-mcp/src/httpClient.ts (HEL-1163).
- [C10] Never weaken the egress guard to make a test pass.
- [C11] Shared Playwright MCP browser: check for an open dialog and that the page is on this lane's dev port before any UI result; never navigate another lane's port.
- [C12] No prod, no release, no concertino sync, no MCP deploy; no claude.ai session link in commits/PRs.

## 1. Order of work

- [x] 1.1 Write the Tests group (4.1-4.4) first, run them, and commit the red run as .txt evidence before any 2.x/3.x code; verify the commit exists before 2.1

## 2. Backend (test-only)

- [x] 2.1 Add shared-test-fixtures/rest-pagination-form.json (limits + cases per design D4); verify every style, every bound at min/min-1/max/max+1, finite non-integers (2.5, 1e2; never NaN), trimming, none/clear/switch cases and the maxRequests-survives-switch case are present

## 3. Frontend

- [x] 3.1 Add frontend/src/features/sources/pagination/restPagination.ts (style table, validateRestPagination, buildRestPagination, bounds); verify 4.1/4.2 go green
- [x] 3.2 Add `pagination?: RestPaginationBody` to RestApiConfigBody; verify typecheck
- [x] 3.3 Add pagination state, setters, reset and validatePagination to useRestSourceForm, with the conditional spread in buildRestSourceConfig; verify the hook tests in 4.3
- [x] 3.4 Gate handlePreview (and handleCreate, belt-and-braces) on validatePagination(); add optional `validate?: () => boolean` (default always-true) to TestConnectionAffordance, passed by RestApiForm only; verify no infer/test request is sent on an invalid config (4.3) and SqlTab/ConnectorsPage tests stay green
- [x] 3.5 Add RestPaginationField.tsx: fieldset+legend, every row a shared FormField (label/optional/hint/error/errorId/hintId, aria-invalid + aria-describedby on the control) around shared Select/TextField; rendered in RestApiForm; verify the RestApiForm tests in 4.3 plus lint/format

## 4. Tests

- [x] 4.1 Jest seam test restPagination.seam.test.ts over the fixture (builder toStrictEqual wire, validator flags errorField); verify red before 3.1, green after, and red under a recorded mutation
- [x] 4.2 Jest GUARD restPagination.guard.test.ts: module bounds equal the fixture limits and schemas/sources/data-source.schema.json $defs; verify red by mutating a schema bound and a TS bound
- [x] 4.3 RestApiForm/useRestSourceForm/AddSourceModal/TestConnectionAffordance jest: set, change, clear each style; no pagination key when unset or cleared; switching style drops style keys but keeps maxRequests; an invalid value blocks infer and test (no /api/sources/infer or /api/sources/test request) with a field error wired via aria-describedby; verify red-first and mutation-proven
- [x] 4.4 Scala RestPaginationFormSeamSpec (parse/toJson over the fixture, limits vs RestPagination constants); verify red by a recorded fixture mutation, and run its shard with sbt testFull
- [x] 4.5 Playwright e2e per design D5: Connector via API (guard-denied base URL, guard unchanged); route-fulfil ONLY POST /api/sources/infer after asserting its body; real POST /api/sources (waitForRequest); assert stored data_sources.config by exact id in helio_hel1899 for a paged and an unpaged source; clean up source+connector by exact id. Fallback only with recorded evidence the live path fails
- [x] 4.6 Visual check on the running lane app: both themes, desktop and 390px phone width, every style's fields and the error state, compared with DESIGN.md; save screenshots under .concertino/runs/HEL-1899/evidence/
- [x] 4.7 Full gates: frontend lint, typecheck, format:check, full jest; the backend shard containing the new spec; openspec validate
