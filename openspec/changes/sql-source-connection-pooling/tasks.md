## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (incl. scripts/concertino/.concertino.env, which only scripts may read); never run env-dumping commands; start servers only via start-servers.sh; never copy env-containing trees.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue by exact id.
- [C4] jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; sbt testFull in shards small enough to finish under it; no background run past the tool timeout.
- [C6] Budget exhausted means escalate.
- [C7] The auditor merges only with gh pr merge --squash --match-head-commit <sha>, never --auto.
- [C8] No prod, no release, no concertino sync, no MCP deploy.
- [C9] No claude.ai session link in PR bodies or commits.
- [C10] Cleanup from the main checkout; stop every server by exact PID first; leave no background watcher.
- [C11] Known CI flakes per the driver list; one literal job rerun for an unlisted unrelated failure, named in the PR; a second parks; a permission refusal parks (never work around it).
- [C12] Red first with mutations, full spec files; commit the red run as .txt before implementation (or keep as evidence and say so in the PR if the hook refuses).
- [C13] All scratch/tool output in the MAIN checkout's .concertino/scratch/HEL-534/ (never /tmp, never inside the worktree), except TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-534 for git-hook runs and test-gate-in-isolation.sh.
- [C14] Lane-private DB helio_hel534 (DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel534, DB_USER=$USER) exported in the same command as start-servers.sh, Playwright, e2e cleanup and any DB-touching jest/hook run; ANTHROPIC_API_KEY exported empty for any backend start.
- [C15] Live verification uses throwaway PostgreSQL / MariaDB servers with no TCP (listen_addresses='' / --skip-networking), sockets and datadirs in .concertino/scratch/HEL-534/, each stopped by exact PID and confirmed gone.
- [C16] Do not touch files owned by in-flight lanes HEL-1771 (helio-mcp tool descriptions, data-source JSON schema descriptions), HEL-1766 (pipeline step config validation, add_pipeline_step docs), HEL-597 (REST driver backoff).
- [C17] Fix-in-PR (owner rule 2026-12-02): file length past CONTRIBUTING.md's ~400-line limit, lint findings and scan findings caused by this PR are fixed in this PR, never raised as follow-up triage or filed; a file this PR creates or grows past ~400 lines is split here with behaviour unchanged (e.g. SqlConnectorDriver.scala, 302 lines today); a file already over the limit and not grown is left to HEL-1944.

## 1. Red first

- [x] 1.1 Write `SqlConnectionPoolSpec` (proxy/fake JDBC connections in the style of `SqlReadOnlyTxnSpec`) covering every spec scenario that does not need a live server: reuse across two borrows (one physical connect), key isolation (two source ids with identical configs never share; fingerprint change closes the old pool), reset-on-borrow order (rollback ONLY when autocommit is off → setReadOnly(false) → setAutoCommit(true) → `DISCARD ALL`, then the read-only begin) AND the same reset on return before the connection is kept idle (design D4 step 5; a failed return reset closes the connection), reset failure closes and reconnects without sending the query on the unreset connection, egress re-check on every borrow (refusal closes the pool, same curated message), physical connect goes through the `connect` chokepoint on the borrowing thread (an injected `connectIsBlocked`/`isBlocked` predicate is honoured on pool growth), idle timeout / max lifetime / pool idle timeout / maxPools LRU / evict / closeAll, overflow beyond maxIdle never waits and is closed on return, mysql and unsaved configs never pooled. The fake connection MUST model pgjdbc's rule that `rollback()` throws SQLSTATE `25P01` when autocommit is on, so an unconditional-rollback reset fails the reuse test; task 4.1(i) is the live backstop. Run the full spec file and the existing `SqlConnectorDriverSpec`/`SqlReadOnlyTxnSpec`; commit the red run as `openspec/changes/sql-source-connection-pooling/evidence/red-run.txt` before any implementation.

- [x] 1.2 Design-gate round-4 notes (binding): split the new spec coverage across two or three cohesive spec files so none passes ~400 lines (C17); keep `SourceService`/`InProcessPipelineEngine` wiring line-for-line and `DataSourceService` net growth at zero where possible (state it in the PR); a read ending in SQLSTATE `57014` is closed, not returned (like class `08`); only `SqlPoolRegistry.default` owns the daemon sweep executor, or `closeAll()` shuts each registry's executor down, so test registries leak no thread; the SqlTab help sentence itself carries the essentials (SELECT-only, not superuser, no file/server-program privileges).

## 2. Pool implementation (design D1, D3–D5)

- [x] 2.1 Add `SqlConnectionPool` + `SqlPoolRegistry` + bounds object in `backend/src/main/scala/com/helio/domain/connectors/`; fingerprint is SHA-256 over length-prefixed fields and never logged. Verify: `SqlConnectionPoolSpec` green.
- [x] 2.2 Pooled entry points `executePooled` / `inferSchemaPooled` / `fetchPooled` on the `SqlConnectorDriver` object (design D4; the `ConnectorDriver` SPI trait and the existing unpooled methods unchanged; non-postgresql delegates to the unpooled path), sharing one private query body with the unpooled path; ResultSet/PreparedStatement closed in `finally`; per-pool and registry locking per D5. Verify: `SqlConnectorDriverSpec`, `SqlConnectorGuardSpec`, `SqlConnectorEgressGuardSpec`, `SqlConnectorRebindingSpec`, `SqlReadOnlyTxnSpec` and the new spec green.
- [x] 2.3 Wire (this also pools `GET /api/data-sources/:id/sample`, which reads through the engine fetch; add a test that two sample reads of a saved pg source reuse one connection) `SourceService.previewSql` → `executePooled`, `SourceService.refreshSql` → `inferSchemaPooled`, `InProcessPipelineEngine` `SqlSource` fetch → `fetchPooled` (passing the `SqlSource`); infer/test/create-envelope/proposal-analyze stay unpooled. Verify: a service-level test shows two refreshes of one saved pg source open one physical connection, and infer, test-connection, create-time sampling (`CreateSourceEnvelope`) and `PipelineProposalAnalyze` each open a fresh connection and create no pool.
- [x] 2.4 `DataSourceService.delete` evicts the source's pool after a successful row delete; `closeAll` registered as a `CoordinatedShutdown` `PhaseBeforeActorSystemTerminate` task following `Main.scala`. Verify: a test deletes a source with an idle pooled connection and observes it closed.

## 3. Mutations

- [x] 3.1 Run and record (in `evidence/mutations.txt`, each with the test that turns red): (a) skip the read-only begin on a reused borrow; (b) skip `DISCARD ALL` on borrow and (b2) skip the whole reset on return — both must be caught by an advisory-lock test (and/or the prepared-statement test), NOT by a search_path test, which rollback alone satisfies; (c) skip rollback of a mid-transaction return; (c2) make the reset rollback unconditional (must turn the reuse test red, via the 25P01 fake); (d) key the registry by fingerprint only (two sources share) and by source id only (credential change reuses); (e) pool growth via `DriverManager.getConnection` directly (bypassing `connect`); (f) no per-borrow egress re-check; (g) no idle/lifetime expiry; (h) no maxPools cap; (i) reuse a connection whose reset failed; (j) pool the mysql dialect. Each must turn at least one named test red; restore and re-run green.

## 4. Live proof (C15)

- [x] 4.1 Throwaway PostgreSQL over a unix socket, real pgjdbc, driving the real pooled `execute` (a harness in scratch, socket factory substituted like HEL-547's `live2`): prove (i) two reads on one physical connection (`pg_backend_pid()` equal), (ii) `set_config('search_path',...,false)` is reverted (by rollback) and a session advisory lock does not survive to the next read NOR stays held while the connection idles after return (`pg_locks` checked from a second session between reads); and record (as documented residual, design D4a) that `setseed` and a dblink named connection (if dblink is available) survive, confined to the one source, (iii) a write bypassing the lexer is still refused with 25006 on the reused connection, (iv) the same query ≥ 6 times across resets raises no prepared-statement error, (v) a mid-transaction return is rolled back. Transcript → `evidence/live-pool-verification.txt`.

## 5. Role guide (design D8)

- [x] 5.1 Write `docs/sql-source-roles.md` (PostgreSQL + MariaDB/MySQL recipes, verification queries, residual risks from HEL-547 PR #1333, HEL-1943 reference); link it from `README.md` and `docs/README.md`. Verify every server-behaviour claim against live throwaway pg and MariaDB servers (C15), transcript → `evidence/live-role-guide-verification.txt`. Include `secure_file_priv`: verify live on MariaDB that an EMPTY value permits `INTO OUTFILE` anywhere the server can write (so the guide says never empty) and how MariaDB handles `NULL` / a dedicated directory; and that the documented pg role cannot `lo_export`, `COPY ... TO` a file, or use dblink.
- [x] 5.2 `SqlTab.tsx` help text recommending a dedicated read-only SELECT-only role and naming `docs/sql-source-roles.md`, with a jest test asserting it renders. Verify: SqlTab test file green (run `cd frontend && nice -n 19 npm ci` first).

## 6. PR

- [x] 6.0 The PR body names design D4a's accepted residual (PRNG seed, dblink/postgres_fdw state, confined to one source/credential/owner) as a deliberate, bounded deviation from the AC's literal "no state leaks between queries".

## 7. Gates

- [x] 7.1 Full gates: backend `sbt testFull` (sharded per C5), frontend jest (3 workers), lint, format:check, typecheck, scala-quality, openspec validate. Transcripts in evidence.
