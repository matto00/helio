## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3 (worktree = main + the untracked change dir). The spawn-cwd guard returned `READY ambient=/home/matt/Development/helio branch=task/sql-connection-pooling-role-guide/HEL-534`.

Artifacts read in full: ticket.md, proposal.md, design.md, tasks.md (C1-C17), both spec deltas, skeptic-design-1.md, skeptic-design-2.md and workflow-state.md. `openspec validate sql-source-connection-pooling --strict` reports "Change 'sql-source-connection-pooling' is valid".

### What I verified (with evidence)

**Round-2 CR1 (reset order): resolved for real, and proven live.**

What the artifacts now say:
- D4 step 3 makes the rollback conditional (`if (!conn.getAutoCommit) conn.rollback()`), followed by `setReadOnly(false)`, `setAutoCommit(true)` and `DISCARD ALL`.
- D4 states the idle invariant.
- D4 says outright that no separate `isValid` runs, which is consistent with the Risks section.
- Task 1.1 requires the fake connection to model pgjdbc's `25P01`-on-autocommit rule.
- Mutation 3.1(c2) requires the unconditional rollback to turn the reuse test red.

To check this is more than a rewording, I ran the revised protocol against real pgjdbc 42.7.13:
- Setup: a throwaway PostgreSQL with `listen_addresses=''` and its unix socket and datadir in `/home/matt/Development/helio/.concertino/scratch/HEL-534/sd3/`. The postmaster (PID 426201) was stopped with `pg_ctl stop -m fast`, and `kill -0` confirmed it gone.
- Harness: `/home/matt/Development/helio/.concertino/scratch/HEL-534/sd3/java/Probe3.java`, which runs the HEL-547 body with a `PreparedStatement` and `setQueryTimeout(30)`, then the D4 reset on return and again on borrow.
- Transcript: `/home/matt/Development/helio/.concertino/scratch/HEL-534/sd3/probe3.txt`. I ran it twice, as superuser and as a NOSUPERUSER role, with the same results both times:
  - Backend pid stays the same across every borrow (`pid stable across all borrows: true`). Reuse now works.
  - An advisory lock is held after the read-only rollback (1), and 0 are held while the connection sits idle after the return reset.
  - The same prepared query ran 8 times across resets (past `prepareThreshold=5`) with no prepared-statement error.
  - A connection returned mid-transaction (autocommit off, statement run) resets cleanly and is reused.
  - Not covered by the artifacts and relevant to D8: with `ALTER ROLE ... SET default_transaction_read_only = on`, which the role guide recommends, `DISCARD ALL` is accepted, and the role setting survives it (`default_transaction_read_only after DISCARD ALL = on`). So the guide's extra layer and the pooled reset do not conflict.
- One probe line is not evidence: the `nextval('s')` line errored 42P01 because I created no sequence. A write on a reused connection is task 4.1(iii)'s job; the `begin` path it runs is unchanged.

**Round-1 CRs 1-4: re-checked, still resolved.**
- Reset on return is D4 step 5 plus the spec scenario "An idle pooled connection holds no lock".
- State classes are enumerated in D4a, and the search_path scenario is now explicitly a rollback check.
- The pooled entry points take a `SqlSource`, and the SPI is unchanged.
- `secure_file_priv` must never be empty, and task 5.1 verifies it live on MariaDB.

**Code claims, re-derived from source:**
- `SqlConnectorDriver.scala`, 302 lines:
  - `connect` is the only chokepoint (shape check, `checkConfigEgress(failOnUnresolvable = true)`, then `EgressConnectGuard.withPredicate(DriverManager.getConnection)`).
  - pg uses `loginTimeout=0`.
  - `execute` leaks `rs`/`stmt` on an exception. The planned `finally` closes are needed.
  - The only connection-level state `execute` sets is autocommit and readOnly; `setQueryTimeout`/`setMaxRows` are statement-level. So the D4 reset covers every JDBC-level mutation the query body makes.
- `SqlSourceConfig` (model.scala:257) has exactly dialect/host/port/database/user/password/query. `buildJdbcUrl` and `connectionProperties` read only the first six, so the D3 fingerprint covers every connect input.
- Saved-source callers: `SourceService.scala:433` (refresh), `:476` (preview) and `InProcessPipelineEngine.scala:842` (run fetch).
- Unsaved callers stay unpooled: `SourceService.scala:253` and `:322`, `PipelineProposalAnalyze.scala:284`, and `CreateSourceEnvelope` via `createSql`.
- `DataSourceService.delete`/`deleteAfterPrecheck` exist (`:639`), and the row delete comes first. `Main.scala:115` has the `CoordinatedShutdown` `PhaseBeforeActorSystemTerminate` pattern.
- `SqlSessionModeReader.read` (pg) reads pgjdbc's tracked `standard_conforming_strings` after the reset. Because `RESET ALL` returns to connection-time values, the HEL-547 session-mode re-check sees the same mode a fresh connection would.
- The HEL-547 ordering is unchanged in D4: the default-mode guard runs before any borrow, then the session-mode re-check and send check, then `begin`, the query, and `end`. The read-only-sql-guard spec's "a rejection in the default escape mode SHALL open no connection" still holds, because step 1 comes before the borrow.

**Ticket ACs, traced to the artifacts:** every pooling AC maps to D3/D4/D5/D6/D7, a spec scenario and a task or mutation. The role-guide ACs map to D8 and tasks 5.1/5.2, and the residual-risk list is complete. The escalate clause is not triggered: D4a's residuals (`setseed`, dblink, postgres_fdw) are not HEL-547 guarantees, and they are confined to one source, credential and owner.

### Verdict: REFUTE

The pooling design is now sound against the pinned driver, live-proven above, and every earlier CR is genuinely resolved. One small but real contract defect remains: the living spec for `sql-database-connector` would contradict the new capability once this change is archived.

### Change Requests

1. **Add MODIFIED deltas for the `sql-database-connector` requirements that pooling contradicts** (`specs/sql-database-connector/spec.md`; proposal "Modified Capabilities").
   - `openspec/specs/sql-database-connector/spec.md:85` "Refresh a SQL data source" says refresh "**re-opens the JDBC connection**".
   - `:67-68` "Preview a SQL data source" says preview "**opens a JDBC connection**".
   - The new `sql-connection-pooling` spec requires consecutive refreshes to reuse one physical connection and NOT open a new one. After archive, two living specs would disagree, and a later agent reading "re-opens" could "fix" the pooling away.
   - The fix: MODIFIED versions of both requirements that say the connection is obtained per the `sql-connection-pooling` capability (pooled for a saved postgresql source, otherwise opened and closed per read). Keep their existing scenarios, `setMaxRows(10)` included, unchanged.
   - While there, the new spec's first requirement names only "preview, refresh and pipeline-run reads". `GET /api/data-sources/:id/sample` (HEL-1628, `SourceSampleService.scala:127`, `engine.loadRowsWithStats`) also reaches `InProcessPipelineEngine.scala:842` and so will be pooled too. Name it in the requirement and proposal, and in design's caller list. It is a saved, access-checked source, so pooling it is correct; it just must not be an unstated side effect.

### Non-blocking notes

- D1 says the registry is "injectable for tests" without saying how (for example a defaulted `registry` parameter on the pooled entry points). The implementer should pick one explicitly, so specs that share the process-wide registry do not leak pools between suites.
- The ticket AC says "no state leaks between queries". D4a's accepted residual (PRNG seed, dblink/postgres_fdw state, all same source) should be named in the PR body as a deliberate, bounded deviation from that literal wording, not left only in design.md.
- Hot-standby/read-replica targets are common for "live warehouse" sources. `DISCARD` is permitted in recovery per PostgreSQL's hot-standby command list, but task 4.1 tests only a primary. If `DISCARD ALL` ever failed there, D4 degrades silently to connect-per-read, which is safe but not pooled. This is optional to probe.
