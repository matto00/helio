## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3 (worktree = main + untracked change dir). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/sql-connection-pooling-role-guide/HEL-534`. Artifacts read: ticket.md, proposal.md, design.md, tasks.md (including C17, added mid-review, confirmed present at line 19), both spec deltas, skeptic-design-1.md.

### What I verified (with evidence)

**Round-1 change requests:**

- **CR1 (reset on return): resolved in intent.** D4 step 5 now runs the reset before the connection goes back to the idle deque, and closes the connection if that reset fails. The spec adds the scenario "An idle pooled connection holds no lock". Mutation (b2) and live task 4.1(ii) (`pg_locks` checked from a second session while idle) cover it. But the reset order it reuses breaks reuse (CR1 below).
- **CR2 (enumerate state classes): resolved.** D4a lists three groups: state cleared by rollback, state cleared by `DISCARD ALL`, and an accepted same-principal residual (`setseed`, dblink, postgres_fdw). The open-ended "escalate if not covered" deferral is gone. Task 4.1(ii) is now an enumerated list. The spec's `search_path` scenario is labelled a rollback check, and mutation (b) is assigned to the advisory-lock and prepared-statement tests.
- **CR3 (pool context entry points): resolved.** `executePooled`, `inferSchemaPooled` and `fetchPooled` on the `SqlConnectorDriver` object take a `SqlSource`, and the SPI trait is unchanged. Checked against the code:
  - The three callers are at `SourceService.scala:476` (execute), `:433` (inferSchema) and `InProcessPipelineEngine.scala:842` (fetch).
  - `SqlSource` carries `id`, `ownerId` and `config` (`DataSource.scala:88`).
  - The existing `inferSchema`/`fetch` overloads accept `resolveContext` but never use it (`SqlConnectorDriver.scala:276-301`), so leaving it off the pooled signatures loses nothing.
  - The unsaved-config callers stay unpooled: `SourceService.scala:253` and `:322`, and `PipelineProposalAnalyze.scala:284`.
- **CR4 (`secure_file_priv`): resolved.** D8 now says the value must never be empty, because empty means no restriction. `NULL` or a dedicated directory is required, and MariaDB's `NULL` handling is to be verified live. Task 5.1 includes that live check.
- **Round-1 notes taken up:** CoordinatedShutdown `PhaseBeforeActorSystemTerminate` (the pattern exists at `app/Main.scala:115`), the pgjdbc cancel-socket note in D6, closing ResultSet/PreparedStatement in `finally`, the D5 locking discipline, and `pg_terminate_backend` in the role guide.

**New: the D4 reset order makes every reuse fail (live-proven, reproduced twice).**

- In pgjdbc 42.7.13, `PgConnection.rollback()` throws when autocommit is on (`PgConnection.java:1056-1062`: `if (autoCommit) throw new PSQLException("Cannot rollback when autoCommit is enabled.", NO_ACTIVE_SQL_TRANSACTION)`). The source is extracted in `/home/matt/Development/helio/.concertino/scratch/HEL-534/skeptic-design-2-src/`.
- The return reset in D4 step 5 ends with `setAutoCommit(true)` and `DISCARD ALL`, so every idle connection sits with autocommit on.
- The borrow reset in D4 step 3 begins with "`rollback()` unconditionally". On every reused connection that call throws. Step 3 then says "Any exception → close the connection and fall through to a fresh `connect`". The result is that no pooled connection is ever reused.
- Live probe setup: throwaway PostgreSQL in `/home/matt/Development/helio/.concertino/scratch/HEL-534/sd2/`, `listen_addresses=''`, unix socket only, real pgjdbc 42.7.13 through a UDS socket factory. Postmaster PID 413192 was stopped with `pg_ctl stop -m fast`, and `kill -0` confirmed it gone.
- The probe ran the HEL-547 body (`setAutoCommit(false)`, `setReadOnly(true)`, `SELECT pg_advisory_lock(42)`, `rollback`), then the D4 step 5 return reset, then the D4 step 3 borrow reset. Both runs gave the same result: all four return-reset steps succeed, then `borrow-reset rollback(): THREW SQLSTATE=25P01 msg=Cannot rollback when autoCommit is enabled.` Harness: `/home/matt/Development/helio/.concertino/scratch/HEL-534/sd2/java/Probe.java`. Transcript: `/home/matt/Development/helio/.concertino/scratch/HEL-534/sd2/probe-borrow-reset.txt`.
- An `isValid` liveness check placed before the rollback does not help. With autocommit on it opens no transaction, so the rollback still throws.
- Why this matters at the design gate: the failure is silent by design. Reads still succeed, but pooling turns into "connect per read plus three wasted round trips". The fake-JDBC proxies planned in task 1.1 (in the `SqlReadOnlyTxnSpec` style) do not model pgjdbc's autocommit check, so the whole red/green unit suite would pass. Only live task 4.1(i) (`pg_backend_pid()` equal) would catch it. That would happen late, and it would push the executor into an unplanned redesign of the protocol that carries the HEL-547 guarantee.

**Other claims checked:**

- `SqlReadOnlyTxn.begin` sets `setAutoCommit(false)` then `setReadOnly(true)`. `end` is a `Try(rollback())` that never throws. The design's description of both is accurate.
- `pgjdbc setReadOnly` throws mid-transaction (`PgConnection.java:952`). So the "rollback before `setReadOnly(false)`" ordering is needed whenever a transaction is open. The fix below keeps it for that case.
- `DataSourceService.delete` exists (`:639`), so the D7 eviction point is real.

### Verdict: REFUTE

Round 1's four change requests are genuinely addressed, not just re-worded. One new defect blocks: the reset protocol at the core of D4, as specified, provably prevents any reuse against the pinned driver, and the planned unit tests cannot detect it.

### Change Requests

1. **Fix the D4 reset order so it does not throw on a connection with autocommit on.** Locations: design.md D4 step 3, and step 5 by reference; tasks 1.1 and 3.1(c); the spec's mid-transaction scenario as needed.
   - Specify the rollback as conditional: "if `!conn.getAutoCommit` then `rollback()`". Then `setReadOnly(false)`, `setAutoCommit(true)`, `DISCARD ALL`. Equivalently, `setAutoCommit(false)` then `rollback()` first.
   - State the invariant: an idle connection has autocommit on, read-only off, no open transaction and no session state `DISCARD ALL` clears.
   - Add a test that fails against the current wording. Either the fake connection in `SqlConnectionPoolSpec` must model pgjdbc's rule (`rollback()` throws `25P01` when autocommit is on), or the reuse proof must be a live/pgjdbc-backed check where two reads give the same `pg_backend_pid()`.
   - List "unconditional rollback on a connection with autocommit on" as a mutation that test turns red.
   - Also resolve the "A liveness check, if used" (D4 step 3) versus "`isValid` on borrow" (Risks) inconsistency: say whether `isValid` runs, and where.

### Non-blocking notes

- D4 step 2 runs `validateConfigShape` and `checkConfigEgress`, then on a miss calls `connect`, which runs both again. That is harmless; the implementer can leave it.
- Task 2.3's "infer/test open fresh ones" should name the create-envelope and proposal-analyze paths in the test as well, or say they are covered by not being wired.
- C17 (file-length rule, mid-review): `SqlConnectorDriver.scala` is 302 lines today, and the three pooled entry points plus `runGuarded` could push it past about 400. The executor should plan where `SqlConnectionPool`/`SqlPoolRegistry` live, as separate files, which task 2.1 already implies.
