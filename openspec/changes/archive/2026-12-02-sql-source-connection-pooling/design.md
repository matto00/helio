## Context

See proposal.md (Why) and ticket.md (acceptance criteria). State on main 7b07fac3d, verified by reading the code:

- `SqlConnectorDriver.connect` is the one connect chokepoint: `validateConfigShape` → `checkConfigEgress` (hostname resolution + denylist, fail closed on unresolvable) → `EgressConnectGuard.withPredicate(predicate)(DriverManager.getConnection(url, props))`. The socket factory (`PgEgressSocketFactory` → `EgressValidatingSocket`) validates the `InetAddress` the socket actually connects to. The predicate travels on a **thread-local** set around the synchronous `getConnection`; `loginTimeout=0` keeps pgjdbc's connect on the calling thread. A connect on any other thread sees the production denylist (fails closed, but ignores an injected test predicate).
- `execute` does: `ReadOnlySqlGuard.check` → `connect` → `SqlDriverSendCheck.check(conn, query, dialect, SqlSessionModeReader.read(conn, dialect))` → `SqlReadOnlyTxn.begin` (autocommit off, readOnly on; on mysql an explicit `SET SESSION TRANSACTION READ ONLY` + flag verification) → prepare/execute → `finally { SqlReadOnlyTxn.end(conn) /* rollback */; conn.close() }`.
- `SqlConnectionProbe.test` (test-connection) does the same with `SELECT 1`.
- Callers with a SAVED source (`SqlSource` with `id` and `ownerId`): `SourceService.previewSql`, `SourceService.refreshSql`, `InProcessPipelineEngine` SQL fetch (reached by pipeline runs AND by `GET /api/data-sources/:id/sample` via `SourceSampleService` → `engine.loadRowsWithStats`; both are saved, access-checked sources, so both are pooled). Callers with an UNSAVED config: `SourceService` infer (`inferSql`), `testSql`, `CreateSourceEnvelope.build` (create-time sampling), `PipelineProposalAnalyze`.
- A SQL source's config cannot be edited through `DataSourceService.update` (name only), but the design must not depend on that.
- Production runs several Cloud Run instances; each has its own process-local state.

## Goals / Non-Goals

**Goals:**
- Reuse physical connections for saved postgresql sources across preview/refresh/run fetch.
- Keep every HEL-547 guarantee per query, and every HEL-952/HEL-998 egress guarantee per physical connection.
- Bound everything the pool retains.

**Non-Goals:**
- Pooling the `mysql` dialect (see D2).
- Pooling unsaved configs (infer/test/create/analyze): there is no source identity to key on, and they are one-offs.
- Capping concurrent physical connections per source (today's behaviour is unbounded; this change bounds what is *retained*, see D5).
- Cross-instance pool coordination.

## Decisions

### D1. A small in-house pool, not HikariCP
A `SqlConnectionPool` (one per source) holding an idle deque of `(Connection, createdAt, lastReturnedAt)` plus a `SqlPoolRegistry` (process-wide default instance `SqlPoolRegistry.default`; each pooled entry point takes a defaulted `registry: SqlPoolRegistry = SqlPoolRegistry.default` parameter, so a spec constructs its own registry with its own bounds and clock and never touches or leaks pools into the shared one). Both in their own files, keeping `SqlConnectorDriver.scala` under the ~400-line limit (C17). On a borrow miss the pool calls `SqlConnectorDriver.connect(config, resolveHost, isBlocked)` **synchronously on the borrowing thread**.

Why not HikariCP (already on the classpath via slick-hikaricp): Hikari opens physical connections on its own `addConnectionExecutor` thread, so (a) the `EgressConnectGuard` thread-local predicate is absent there (a wrapper `DataSource` could re-set it, but that moves the security boundary onto a pool thread we don't control); (b) a connect failure becomes a borrower waiting the full `connectionTimeout` while Hikari retries in the background, then a `SQLTransientConnectionException` — changing today's immediate, curated failures (egress refusal message verbatim, "SQL execution failed"); (c) each pool brings its own housekeeping/adder/closer threads; (d) Hikari's reset-on-return covers autocommit/readOnly/isolation/catalog/schema only, not session GUCs, temp objects, advisory locks — so we would write the reset ourselves anyway. A hand-rolled pool keeps the physical connect literally the same call as today, which is what makes "the egress guard runs for every new physical connection" true by construction. Apache commons-pool2 was rejected for the same thread/semantics reasons plus a new dependency.

### D2. postgresql only
The ticket's rescope is "hardening the postgresql path". A pg session can be fully reset with one server command (`DISCARD ALL`: `SET SESSION AUTHORIZATION DEFAULT; RESET ALL; DEALLOCATE ALL; CLOSE ALL; UNLISTEN *; SELECT pg_advisory_unlock_all(); DISCARD PLANS; DISCARD TEMP; DISCARD SEQUENCES`), and pgjdbc recognises `DISCARD ALL` and invalidates its server-prepared-statement cache. The mysql reset (COM_RESET_CONNECTION / Connector/J `resetServerState` → change-user) is version- and driver-property-dependent across MySQL/MariaDB, and HEL-547 already found Connector/J's read-only handling version-gated on MariaDB 10.x. Pooling mysql would need its own live proof matrix; it stays unpooled (unchanged code path). Follow-up candidate, not this ticket.

### D3. Key: (source id, owner id) → pool, guarded by a credential fingerprint
Registry map key = `(DataSourceId, UserId)`. Each pool records the SHA-256 fingerprint of `dialect | host | port | database | user | password` (length-prefixed fields, so no concatenation ambiguity) it was created for. On borrow, if the source's current fingerprint differs, the old pool is removed and closed (all idle connections closed; in-flight connections are closed on return because their pool is closed) and a new pool is created. Two sources never share a pool even with identical configs (the id is in the key). The fingerprint is never logged; a pool's log identity is the source id only. The plaintext config lives only inside the pool object (it must, to connect), exactly as it lives in the `SqlSource` today.

### D4. Borrow / return protocol (the HEL-547 guarantees on every borrow)
The SPI trait `ConnectorDriver[Config]` is NOT changed (its `inferSchema`/`fetch` already declare default arguments, and a defaulted overload is not allowed; changing the trait would drag in `RestApiConnectorDriver` and `ConnectionTest`). Instead `SqlConnectorDriver` gains three object-level pooled entry points used only by the three saved-source callers:

- `executePooled(source: SqlSource, maxRows, resolveHost, isBlocked)` — used by `SourceService.previewSql`;
- `inferSchemaPooled(source: SqlSource, resolveHost, isBlocked)` — used by `SourceService.refreshSql`;
- `fetchPooled(source: SqlSource, maxRows, resolveHost, isBlocked)` — used by `InProcessPipelineEngine`'s `SqlSource` fetch.

Each takes the `SqlSource` (for `id`, `ownerId`, `config`) and, when `config.dialect != "postgresql"`, delegates to the existing unpooled `execute`/`inferSchema`/`fetch` unchanged. The existing unpooled methods and the SPI overrides stay exactly as they are. Internally the pooled and unpooled paths share one query body (refactored into a private `runGuarded(conn, config, maxRows)`), so only acquisition/release differ:

1. `ReadOnlySqlGuard.check(query)` (unchanged, before any connection).
2. **Borrow:** `validateConfigShape` + `checkConfigEgress(failOnUnresolvable = true)` on EVERY borrow (refusal → close the source's pool, throw the same typed exception → same curated message). Then take an idle connection, discarding (closing) any that are past max lifetime, past idle timeout, or `isClosed`; if none, `connect(...)` on this thread.
3. **Reset before use (every reused connection):** `if (!conn.getAutoCommit) conn.rollback()` (pgjdbc throws SQLSTATE `25P01` on `rollback()` when autocommit is on, so the rollback is conditional), then `setReadOnly(false)`, `setAutoCommit(true)`, `DISCARD ALL`. No separate `isValid` liveness check runs: `DISCARD ALL` itself is the round-trip that proves the connection alive, and a dead connection fails it and is replaced by a fresh `connect`. **Idle invariant:** a connection in the idle deque has autocommit on, read-only off, no open transaction and no state `DISCARD ALL` clears (it got there only through the return reset of step 5). Any exception → close the connection and fall through to a fresh `connect` (a reset failure never fails the read and never lets a query run on the unreset connection). A freshly connected connection is in connection-time state and is not reset.
4. Shared query body: `SqlDriverSendCheck.check(conn, query, dialect, SqlSessionModeReader.read(conn, dialect))` → `SqlReadOnlyTxn.begin` → query → `SqlReadOnlyTxn.end` (rollback). `ResultSet` and `PreparedStatement` are closed in `finally` (today they leak on an exception and `conn.close()` hides it; a pooled connection would keep them). The session-mode read happens after the reset, so it reads the connection-time mode.
5. **Reset on return as well:** after `SqlReadOnlyTxn.end`, the same reset as step 3 (`rollback`, `setReadOnly(false)`, `setAutoCommit(true)`, `DISCARD ALL`) runs BEFORE the connection is pushed to the idle deque. Reason (proven live by the design-gate skeptic, `.concertino/scratch/HEL-534/skeptic-design-pg/probe1.txt`): a session advisory lock taken by an accepted `SELECT pg_advisory_lock(n)` survives the read-only transaction's rollback; without a reset on return it would stay held on the customer's database while the connection idles (today `conn.close()` releases it at once). If the return reset fails, or the pool is closed, or the connection is past max lifetime, or the read failed with a SQLSTATE class `08` exception, or `isClosed`, or the idle deque is full → close the connection instead of pooling it. Reset-on-borrow (step 3) remains the guarantee before use; reset-on-return is what keeps an idle connection holding no lock or transaction on the user's server.

### D4a. Session state the reset does and does not clear (decided now, not deferred)
Reachable from a query the HEL-547 guard accepts (any single non-denied statement: `SELECT <function>(...)`; `SET`/`RESET`/`DISCARD`/`LISTEN`/`DECLARE`/`PREPARE` are guard-refused leading keywords), verified live by the design-gate skeptic:

- **Cleared by the read-only transaction's rollback alone:** session GUCs set by `set_config(name, value, false)` inside the transaction (e.g. `search_path`).
- **Cleared by `DISCARD ALL`, not by rollback:** session advisory locks (`pg_advisory_lock`), pgjdbc/server prepared statements, any `SET ROLE`/session authorization, temp objects (not creatable anyway: `CREATE` is guard-refused and refused in a read-only transaction).
- **Not cleared by `DISCARD ALL` (accepted residual):** the PRNG seed (`setseed`), dblink named connections (`dblink_connect`), the postgres_fdw connection cache, and other non-transactional extension state. Accepted as a same-principal residual: the pool key confines a connection to one saved source, one credential fingerprint and one owner, and the only query that ever runs on a pool is that source's stored query, so no state can cross sources, credentials or owners. The role guide lists dblink/postgres_fdw among what the Helio role must not be able to use, which also removes the dblink case.

So the mutation "skip `DISCARD ALL`" is caught by the advisory-lock tests (and the prepared-statement test), NOT by a `search_path` test (rollback alone reverts that).

### D5. Bounds (constants in one object, tests may inject smaller ones)
- `maxIdlePerPool = 2` retained idle connections. Concurrent reads beyond that open extra connections (as today) that are closed on return when the deque is full — no borrower ever waits, so no new timeout failure mode.
- `idleTimeout = 5 min` per connection; `maxLifetime = 30 min` per connection (checked on borrow and by the sweep).
- `poolIdleTimeout = 10 min` without a borrow → the whole pool is closed and removed.
- `maxPools = 64` per process; creating pool 65 closes the least-recently-borrowed pool first.
- Sweep: on every registry access (borrow) plus one shared daemon `ScheduledExecutorService` tick every 60 s (single thread for all pools, daemon so it never blocks shutdown) that closes expired connections and idle pools. Shutdown: `registry.closeAll()` is registered as a `CoordinatedShutdown` `PhaseBeforeActorSystemTerminate` task, following the existing pattern in `Main.scala`.
- Concurrency: each pool's idle deque, closed flag and fingerprint are guarded by one lock per pool, and the registry map by its own lock (no I/O, no connect, no reset while holding either; connections are taken out under the lock and closed/reset outside it). A sweep closes only connections it removed from the deque under the lock, so it never races a borrower that already took one; a borrower for fingerprint F2 replaces the F1 pool under the registry lock, so it can never receive an F1 connection, and an F1 connection returned after the swap finds its pool closed and is closed.
- Retained-connection ceiling per process = `maxPools × maxIdlePerPool` = 128.

### D6. Why reuse does not bypass the egress guard (DNS rebinding)
The egress risk the guard closes is "a name that resolves to an internal address at connect time". A pooled connection is a TCP connection to an address that `EgressValidatingSocket` **already validated at the moment that connection was opened**; reuse performs no DNS lookup and opens no socket, so a later rebind of the hostname cannot redirect it — rebinding can only influence *new* connects, and every new connect is the unchanged `connect` call with the socket-level check (D1). What reuse does change is that an address allowed at time T stays in use until max lifetime even if the hostname later points elsewhere or the denylist grows. That window is bounded by `maxLifetime = 30 min` and `idleTimeout = 5 min`, and narrowed further by D4 step 2: every borrow re-resolves the hostname and refuses (closing the pool) if it now resolves to a blocked address. Residual (accepted, documented): a hostname that re-resolves to an *allowed* address while an idle connection to its *previous* allowed address is reused — both addresses passed the guard, so no policy is crossed. Pre-existing, noted for completeness: pgjdbc's query-timeout cancel opens a new socket to the connection's HostSpec on its timer thread, outside `connect`; it goes through `EgressValidatingSocket` with the production denylist (thread-local unset), so it fails closed, but pooling lengthens the life of the HostSpec it targets (bounded by max lifetime).

### D7. Local eviction on delete; other instances via idle timeout
`DataSourceService.delete` (after a successful row delete) calls `registry.evict(sourceId)`. Other deletion paths (inline cleanup, user deletion cascade) and other instances are covered by D3 (a deleted source is never borrowed again) and D5 (`poolIdleTimeout` closes it within 10 min). No cross-instance messaging.

### D8. Role guide
`docs/sql-source-roles.md`: why (HEL-547's layers and what only a role stops), PostgreSQL recipe (`CREATE ROLE helio_reader LOGIN PASSWORD ... NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS`, `GRANT CONNECT`, `GRANT USAGE ON SCHEMA`, `GRANT SELECT ON ...`, `ALTER DEFAULT PRIVILEGES`, never grant `pg_write_server_files` / `pg_read_server_files` / `pg_execute_server_program`, revoke EXECUTE on `lo_export`/`lo_import` from PUBLIC where present, do not install/expose `dblink`/`adminpack` to the role, `ALTER ROLE ... SET default_transaction_read_only = on` as a further layer), MariaDB/MySQL recipe (`CREATE USER`, `GRANT SELECT ON db.*` only, no `FILE`, no `SUPER`, no `EXECUTE` on procedures that write — HEL-1943, `secure_file_priv` NEVER empty — an empty value means no restriction at all — but `NULL` (disables file import/export, where the server supports it; MariaDB's handling verified live) or a dedicated directory), how to verify (`\du`, `SHOW GRANTS`), dblink/postgres_fdw/adminpack listed as extensions the Helio role must not be able to use (they also carry state `DISCARD ALL` does not clear, D4a), a note that a role whose LOGIN is revoked keeps existing pooled sessions until max lifetime (30 min) so users cutting access immediately should `pg_terminate_backend` Helio's sessions, and a "Residual risks" section copying HEL-547 PR #1333's list. Every recipe statement the guide makes about server behaviour (e.g. that the role cannot `lo_export`, cannot `COPY TO` a file, that `secure_file_priv` refuses `INTO OUTFILE`, that FILE-less users are refused) is checked against live throwaway servers and the transcript kept as evidence. Linked from `README.md` and `docs/README.md`; `SqlTab.tsx` gets a one-sentence help line naming the guide's path (no new link pattern into the repo is introduced).

## Risks / Trade-offs

- [`DISCARD ALL` interacts with pgjdbc's prepared-statement cache] → pgjdbc tracks `DISCARD ALL`/`DEALLOCATE ALL` command completion and invalidates its cache; a live test runs the same query ≥ 6 times on one pooled connection (past pgjdbc's `prepareThreshold=5`) across resets to prove no `prepared statement "S_n" does not exist` error.
- [State `DISCARD ALL` does not clear] → enumerated in D4a and accepted as a same-principal residual (confined to one source/credential/owner); live tests cover each cleared class.
- [A broken connection reused] → the borrow reset's `DISCARD ALL` round-trip fails on a dead connection, which is then closed and replaced by a fresh `connect` (no failed read); SQLSTATE class `08` on return closes it.
- [Memory/threads] → one sweep thread total; ≤ 128 retained connections per process.
- [Tests depending on the injected egress predicate] → physical connects stay on the borrowing thread (D1), so injected predicates keep working.
- [Behaviour change for concurrent reads] → none: no waiting, overflow behaves exactly as today.

## Migration Plan

No migration, no config, no API change. Rollback = revert; pools are process-local and vanish on restart.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script invoked by `.husky/pre-commit` is touched.
