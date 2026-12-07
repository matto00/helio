## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env); no env-dumping commands; servers only via start-servers.sh
- [C2] Quoted heredocs only (<<'EOF')
- [C3] No pkill/pgrep/killall; exact PIDs; stop-servers.sh
- [C4] jest 3 workers, Playwright 2 total, sbt -J-Xmx3g, nice -n 19
- [C5] Bash timeout 600000; sbt testFull in shards finishing under it
- [C12] Red first with mutations, red run committed as .txt before implementation
- [C13] Scratch only in main checkout .concertino/scratch/HEL-1864/
- [C14] Lane-private DB helio_hel1864, DATABASE_URL exported in the same command as start-servers.sh/Playwright/jest
- [C15] No test hits a real external database; TLS verify proven against a local test server with a self-signed cert (refuse) and the opt-out (connect)
- [C16] Do not break HEL-1987 rows-pool wiring (SourceReadLimits, SqlRowReader); do not touch AssistantToolExecutor/AssistantSystemPrompt (HEL-1862) or scripts/check-migration-versions.mjs (HEL-1996)
- [C17] The TLS mode must join SqlPoolRegistry.fingerprint so a pool built for another mode is never reused
- [C18] No repo-tree copies in scratch (no cp -r/git archive/rsync of the repo); compare via `git worktree add --detach <scratch-path> <sha>` and remove it after. The temporary insecure-default probe (D6 (a)(ii)) is never committed.

## 1. Red first

- [x] 1.1 Test-runtime cert helper (keytool PKCS12, self-signed; nothing committed or printed) and the fake Postgres and MySQL TLS servers (design D6)
- [x] 1.2 Specs (design D6): `SqlTls` mapping table; payload `tlsMode` validation; fingerprint differs by mode; Postgres verify refuses self-signed, no-TLS and host-mismatch (trusted via `testTrustStore`) servers with `SqlTlsRefusedException` and no credentials sent, with a trusted-`localhost` positive control; MySQL verify refuses self-signed, host-mismatch and no-`CLIENT_SSL` servers, with a trusted-`localhost` positive control; Postgres insecure connects to embedded-postgres and completes TLS to the self-signed fake; MySQL insecure sends a plaintext HandshakeResponse to a no-TLS fake and completes TLS to a self-signed fake; an insecure broken-TLS failure keeps the generic message; sample route and dry run answer 422 with the message; a run's errorLog is `Source "<name>": <message>`
- [x] 1.3 Run them, save the failing output as `.txt` evidence and commit it before implementation (C12)

## 2. Backend

- [x] 2.1 `SqlTlsMode` ADT on `SqlSourceConfig` (default `Verify`); `tlsMode` on `SqlSourceConfigPayload` with checked decode (400 naming `tlsMode`) and type-only stored decode (unknown → `Verify`); `fromDomain` writes it; codec `jsonFormat9`
- [x] 2.2 New `SqlTls.scala` mapping (design D2) with `SqlTlsPgSslFactory`, `SqlTlsPgHostnameVerifier`/`SqlTlsHostMismatchException` and the `private[connectors]` `testTrustStore` seam; `buildJdbcUrl`/`connectionProperties` use it; no TLS literal elsewhere; `SqlConnectorDriver.scala` stays under ~400 lines
- [x] 2.3 `SqlPoolRegistry.fingerprint` includes `tlsMode` (C17)
- [x] 2.4 Classification exactly per design D4 (Verify only; five typed triggers, driver-localizer equality for the two no-TLS cases, no Helio text match), each trigger probed and recorded; both carrier pieces of design D4 — `fetchPooled`/`fetch` raise a source-named `SourceReadLimitException` for a TLS refusal (engine surfaces: run errorLog, dry run, step/Output preview, sample → 422), AND `SqlTlsRefusedException` is handled beside `SqlEgressRefusedException` in every `.left.map` with `SourceReadLimits.isLimitError` gaining `e == SqlTls.RefusedMessage` (refresh, source preview, infer, analyze-proposal → 422); `isBusyError` false
- [x] 2.5 `SourceConfigEditService`: `tlsMode` editable and tuning-only (no fetch)
- [x] 2.6 Schemas: `data-source`, `create-pipeline-request`, `pipeline-proposal`, `patch-data-source-request` gain optional `tlsMode` enum
- [x] 2.7 Migration `V<next>__sql_sources_tls_mode_grandfather.sql` with the NO FORCE/FORCE RLS bracket; migration spec on the non-superuser Flyway harness proving rows are updated and already-set rows are untouched
- [x] 2.7a After 2.1-2.4 land and BEFORE editing any existing spec: the whole-suite red run of design D6 (a)(i) (8 shard legs, foreground, raw `.txt` each), then the `Insecure`-default control run of the red set (a)(ii) with its probe diff recorded and reverted; write `.concertino/runs/HEL-1864/evidence/tls-fixture-files.txt` = admitted specs (red under Verify, green under the probe) with messages, each mapped to its one edit target
- [x] 2.75 Existing suite per design D6 (a)-(c): the `SqlTestTls` helper / JSON `"tlsMode":"insecure"` edits applied to exactly the mapped edit targets, nothing else in those hunks; PR body names the green-but-no-longer-connecting specs; re-run the same shards green (evidence `.txt`); frontend/MCP body-assertion tests only add `tlsMode`; `SqlConnectorDriverSpec` URL assertion rewritten against `SqlTls`; `SqlConnectorTlsSpec` prefer→`Insecure`, new `Verify` refusal, `Verify` end-to-end positive control with `testTrustStore`, `require` cases kept meaningful; seam fixtures regenerated for `tlsMode`
- [x] 2.8 Mutation: revert the verify mapping per dialect, show the refusal specs fail; restore

## 3. Frontend

- [x] 3.1 `dataSource.ts` types; SQL create tab TLS control (on by default) with the warning when off; `buildConfig()` always carries `tlsMode`, so infer, test and create all honour it (tested)
- [x] 3.2 `EditSourceSettingsSql`: control prefilled, warning while `insecure`, sends only `{tlsMode}` when it is the only change, no re-read confirmation for it
- [x] 3.3 `SourceDetailPanel` shows the warning for an `insecure` SQL source with the settings form closed (pagingWarning pattern/tokens), absent for `verify`
- [x] 3.4 (in-browser check in both themes: evaluation-1.md Phase 3) Jest tests for all of the above; DESIGN.md compliance; check both themes in the running app

## 4. helio-mcp

- [x] 4.1 `create_sql_data_source` accepts `tlsMode`; result carries `tlsWarning` when `insecure`
- [x] 4.2 Full (non-lean) `list_data_sources` items carry `tlsWarning` for `insecure` SQL sources; lean listing stays pinned to `{id,name,tag,type}`; `get_workspace_context` unchanged
- [x] 4.3 `update_data_source` accepts `tlsMode` in its strict SQL schema and description (no longer "create-only"); result carries `tlsWarning` when `insecure`; `create_pipeline` inline SQL root forwards `tlsMode` and its result carries `tlsWarning` for an insecure inline root; tests for each
- [x] 4.4 Seam fixture `shared-test-fixtures/sql-tls/` pinning the warning text in frontend and MCP; tests

## 5. Docs and verification

- [x] 5.1 `CLAUDE.md` source docs: `tlsMode`, defaults, opt-out, editable via PATCH, grandfathering, the curated message
- [x] 5.2 Gates: lint, typecheck, format, jest (3 workers), relevant sbt shards (connectors, sources, persistence, protocols), helio-mcp tests
- [x] 5.3 (UI half performed by the evaluator, evaluation-1.md Phase 3; migration applied on the lane DB) Lane DB `helio_hel1864`: start servers with it, create a SQL source in the UI, confirm the default control state and the warning on opt-out; the migration applied on the lane DB
- [x] 5.4 Write `files-modified.md` handoff
