## Context

See proposal.md (Why). Facts this design relies on, each verified in Planning against main af2a9bbea and HEL-1961's
head (`origin/bug/bound-default-rest-read-heap/HEL-1961`):

- **One choke point.** Every SQL read (unpooled `execute` and pooled `executeSaved`, so runs, dry runs, sample,
  preview, refresh, inference, create) goes through `SqlConnectorDriver.runGuarded` → `queryRows`
  (`SqlConnectorDriver.scala:184-235`). `queryRows` sets `setQueryTimeout(30)` and `setMaxRows(maxRows)`, sets no fetch
  size, and materialises every non-numeric/boolean column with `rs.getString(i)` into a `Map[String, JsValue]` per row.
- **Dialects:** `postgresql` (pgjdbc 42.7.13) and `mysql` (Connector/J 8.3.0), `backend/build.sbt:287,308`.
- **Autocommit is already off.** `SqlReadOnlyTxn.begin` (`SqlReadOnlyTxn.scala:27-31`) calls `setAutoCommit(false)`
  before the query, which is the precondition for pgjdbc cursor-based fetching with a fetch size.
- **pgjdbc refuses before allocating.** Bytecode of `org.postgresql.core.PGStream.receiveTupleV3` (42.7.13): it reads
  the DataRow length, computes the row's data size, calls `increaseByteCounter(size)` (which throws `PSQLException
  "Result set exceeded maxResultBuffer limit"` when the running count passes the `maxResultBuffer` connection property),
  and only THEN allocates the per-column `byte[]`. So `maxResultBuffer` bounds the bytes the driver holds before a large
  value is allocated. **The counter is per fetch batch** (measured by the design-gate skeptic against the lane DB,
  `skeptic-design-1.md`, probes in the main checkout's `.concertino/scratch/HEL-1963/skeptic/`: with a 4 MiB limit and
  1 MiB rows, fetch size 3 passes and fetch size 5 fails; sequential queries on one connection do not accumulate; a
  single 6 MiB row is refused). On a refusal pgjdbc closes the connection itself and throws with SQLSTATE `08S01`.
- **Connector/J checks a packet before allocating.** `com.mysql.cj.protocol.a.SimplePacketReader.readHeader` compares
  each packet's length with the `maxAllowedPacket` property and throws `CJPacketTooBigException` before reading the
  payload. A row over 16 MiB - 1 is split into several packets (`MultiPacketReader`, constant 16777215), each checked
  separately. So a client `maxAllowedPacket` below 16 MiB refuses every row larger than it (any row over the value is
  either one packet over the value, or starts with a full 16 MiB - 1 packet, which is also over it).
  `NativeProtocol.initServerSession` overwrites the client value with the server's `max_allowed_packet` only when the
  client value was not set explicitly or the server's is smaller (skeptic disassembly,
  `scratch/HEL-1963/skeptic/nativeprotocol.javap.txt:5200-5234`), so an explicitly set 8 MiB is kept against a 64 MiB
  server. Task 1.3 confirms this against a real server.
- **The engine's SQL arm does not consult `isLimitError`.** `InProcessPipelineEngine.scala:820` is the REST arm; the SQL
  arm (`:836-838`, identical on HEL-1961's head) maps `Left(err)` to `IllegalArgumentException`, which
  `PipelineRunTerminalWrites.scala:105-109` reports as "Pipeline execution failed". But a FAILED future from
  `SqlConnectorDriver.fetchPooled` passes through that arm's `flatMap` untouched, and `fetchPooled(s: SqlSource, ...)` is
  called only by the engine (`:837`, grep of `backend/src/main`). `PipelineRunTerminalWrites.scala:107`,
  `PipelineRunSupport.scala:39` and `SourceSampleService.scala:148` already surface a `SourceReadLimitException`'s
  message. So the driver can deliver a named limit error to runs, dry runs and the sample without an engine edit (D5).
- **The other SQL paths pass the driver message through unnamed.** Refresh, preview, inference and create
  (`SourceService.scala:249, 317, 407-413, 450-456`, `PipelineProposalAnalyze.scala:283`) return the driver's `Left`
  text as is. Those files are off-limits (HEL-1984, HEL-1985), and the user is already looking at that one source on
  those paths, so they show the curated message without the source name (D5).
- **Pooled connections.** `SqlPooledAccess.release` (`:55-60`) keeps a connection unless the failure carries SQLSTATE
  class 08 or 57014 somewhere in its cause chain, then runs `rollback` + `DISCARD ALL`.
- **Baseline.** HEL-1012's `LargeReadHeapSpec` measured `S4 sql 25000 rows x 10 cols` (20-char strings) at 43.4 MB, but
  on an in-memory synthetic `Seq[Map[String, JsValue]]` (`LargeReadHeapSpec.scala:142-152`), not through JDBC, so it is
  not directly comparable to a JDBC read. Its method (double-GC before, background after-GC sampler during the read,
  MB = 1,048,576 bytes) is the format this change reuses. Embedded PostgreSQL (`io.zonky.test embedded-postgres 2.0.7`)
  is available to tests.
- **Sibling HEL-1961 (PR #1370, not merged).** It raises the modelled prod heap to 1,536 MB (2 GiB container) and adds
  REST-only body/parse pools (`DefaultReadPools`, `ReadReservations`) keyed to REST pages and connector owners. Its D6
  names, as an unbounded per-instance residual, "the rows a read keeps ... the same for every source kind (SQL and CSV
  included)", priced per run by `RunLimits`. It keeps `RunLimits` and the draft-preview budget at 192 MB.

## Goals / Non-Goals

**Goals:** (1) no single SQL value or batch can be allocated past a stated byte limit; (2) each SQL read's heap stays
within a stated per-read budget of 192 MB, or the read is refused with a curated message naming the limit; (3) no
realistic read changes; (4) before/after measurement in HEL-1012's format.

**Non-Goals:** a per-instance bound across concurrent SQL reads (see D7: stated honestly, not built); changing REST
reads, HEL-1961's pools or HEL-1012's opt-in permit; a new per-source config field; changing the 30 s read time limit (kept, and
extended to cover the whole batched read, D2a);
the status code of a limit refusal (HEL-1964).

## Decisions

### D1. Budget: 192 MB per read

`SqlReadBudgetMb = 192`: the figure the ticket names, and parity with `RunLimits` and the draft preview, which HEL-1961
keeps at 192 MB per run / per instance against its 1,536 MB heap (12.5% of it). Alternative rejected: 384 MB (HEL-1961's
REST page budget): a SQL read whose whole source load needs more than 192 MB at 25,000 rows is far beyond any realistic
shape (D6), and the SQL read hands its frame on to a walk that `RunLimits` already prices at 192 MB.

**What the 192 MB covers.** The whole SQL source load as a run performs it: the driver's batch, the kept JSON rows,
and the engine's conversion of them into the frame handed to the walk (`outcomeOf`, then
`JsonFlattener.detectMapPaths` and `PipelineRowJson.jsRowToRow` at `InProcessPipelineEngine.scala:840-842`, while the
JSON rows are still live). The estimate (D4) is fitted against that full-path peak, not the row loop alone, and the
boundary shape B1 (D6) proves the bound for the largest read the budget admits. After the load, the frame belongs to
the walk and `RunLimits` (unchanged).

### D2. PostgreSQL: stream with a fetch size, and cap the driver buffer with `maxResultBuffer`

- `stmt.setFetchSize(SqlFetchRows)` on PostgreSQL. Autocommit is off and the statement is forward-only, so
  pgjdbc uses a portal and fetches in batches (sized as below); `setMaxRows` still caps the total.
- The connection property `maxResultBuffer = SqlFetchBufferBytes` (bytes, a plain number, never a percentage) is set in
  `SqlConnectorDriver.connectionProperties` for `postgresql`, so it applies to the unpooled path and to every pooled
  connection (both are built from those properties; task 2 confirms the pool uses them).
- `SqlFetchBufferBytes = 32 MiB`. The limit is per fetch batch (Context): one batch holds at most 32 MiB of raw driver
  bytes, so one row can be up to 32 MiB. Task 1.2 re-measures the per-batch semantics with its own committed
  transcript.
- **Round-trip cost.** A cursor read costs `ceil(rows / fetchSize)` sequential round trips where today's read is one
  streamed response. Added time = round trips x RTT. With a fixed 100-row batch: 1,000 rows = 10 trips (10 ms at 1 ms
  RTT, 0.1 s at 10 ms, 0.5 s at 50 ms); 25,000 rows = 250 trips (0.25 s / 2.5 s / 12.5 s). Prod reads customer
  databases from Cloud Run over the network, so a fixed 100 is too small for ordinary tables.
- **Batch sizing: a fixed `SqlFetchRows = 500`, no adaptive fetch.** pgjdbc's `adaptiveFetch` was considered and
  rejected on measurement (design-gate round 4, `skeptic-design-4.md`, probes in the main checkout's
  `.concertino/scratch/HEL-1963/skeptic4/`): it sizes each batch as `maxResultBuffer / widest row so far` with no
  headroom, so once rows pass about 6.7 KiB any later rows slightly wider than the earlier ones overflow the batch and
  the whole read is refused (a 100 x 100 B then 5,900 x 8 KiB table, about 48 MB, was refused; so were 25,000
  near-uniform 8 KiB rows when the id column gained a digit). A fixed size has one predictable refusal rule.
  Cost: 25,000 rows = 50 round trips (0.05 s at 1 ms RTT, 0.5 s at 10 ms, 2.5 s at 50 ms); 1,000 rows = 2 trips.
  `driverReserve` (D4) stays `SqlFetchBufferBytes`. `adaptiveFetch` is NOT set (pgjdbc's default, off); task 1.2
  asserts it is off.
- Task 1.2 proves on pgjdbc 42.7.13 (probe, with the driver's own batch-size trace) that the fixed size is honoured
  (every Execute carries limit 500 until the last), that `maxResultBuffer` is counted per batch against the limit (the
  counter recorded per batch for a growing-width shape), and that a row larger than `maxResultBuffer` is still refused
  before allocation. The choice and its reason are recorded in measurements.md.
- **Decision on the cost.** R1 and R2 at 25,000 rows are timed BEFORE (task 1.1) and AFTER (task 5.1) through a
  delaying TCP proxy in front of embedded PostgreSQL that adds 10 ms to each server-to-client turn (a small in-test
  forwarder; the executor may name an equivalent, stated in measurements.md), alongside the loopback numbers and the
  observed number of round trips. **STOP rule:** if AFTER is more than 1.0 s slower than BEFORE for R1 or R2 at
  10 ms, STOP and report with the numbers (the orchestrator escalates; it does not ship a silent latency regression).
- **Trade-off stated (the one refusal rule).** A PostgreSQL read is refused by the fetch limit exactly when some batch
  of 500 consecutive rows (rows 1-500, 501-1,000, ...) holds more than 32 MiB of wire data, i.e. its rows average over
  about 64 KiB, or when one row alone is over 32 MiB. It does not depend on earlier rows' widths. A read can be refused
  this way although its total would fit the budget: for example 500 documents of 70 KiB (about 35 MB) is refused, and
  measurements.md names that case plainly (AC3). Rows of up to about 64 KiB on average, however their width varies
  from batch to batch, are never refused by the fetch limit; the D4 budget then governs the total. The PostgreSQL
  message (D5) says "batch", not "row", so it is true in every case.

### D2a. A whole-read deadline survives the switch to batched fetching (both dialects)

**The defect it closes.** Today `stmt.setQueryTimeout(30)` bounds the whole read, because the driver receives the
entire result inside `executeQuery`. With a fetch size (D2) or MySQL streaming (D3), pgjdbc 42.7.13 starts and stops
its timer around `executeQuery` only; later batches fetched by `rs.next()` run with no timeout (design-gate round 5,
`skeptic-design-5.md`, probe in the main checkout's `.concertino/scratch/HEL-1963/skeptic5/`: 6,000 rows of about
1 ms each with a 2 s timeout were cancelled at 2.01 s without a fetch size and completed in 12.21 s with fetch size
500). Nothing else in the SQL driver or the engine bounds read time, so a slow read would hold a blocking thread and a
connection indefinitely.

**Mechanism.** `SqlRowReader` arms one deadline for the whole read, `SqlReadTimeoutSeconds = 30` (the same 30 s as
today, now in `SqlReadLimits` and later `SourceReadLimits`, replacing the `30` literal at `SqlConnectorDriver.scala:205`,
which keeps calling `setQueryTimeout(SqlReadTimeoutSeconds)` for the execute itself):
- Before `executeQuery`, it schedules one task on a single shared daemon `ScheduledExecutorService` (one per JVM,
  owned by `SqlRowReader`, daemon thread, named) to run at the deadline. The task aborts the connection
  (`conn.abort(<a direct executor>)`), which closes the socket and so unblocks a thread waiting in a fetch on either
  driver.
- Exactly one of "the read finished" and "the deadline fired" wins, via one `AtomicInteger` state flipped by
  compare-and-set: the timer aborts only if it moves the state from RUNNING to TIMED_OUT; the reader's `finally`
  moves it from RUNNING to FINISHED and cancels the scheduled task. So a timer that fires just as a read completes
  either loses (no abort, the connection goes back to the pool as today) or wins (the read is reported as timed out,
  even if its rows were all received, and the aborted connection is never reused).
- **Result of a deadline refusal:** the same outcome a timed-out read has today, the generic `"SQL execution failed"`.
  The deadline is NOT a `SqlReadLimitException`: it is its own `SqlReadDeadlineException` (thrown by the reader whenever
  the state is TIMED_OUT, whatever the driver threw on the aborted socket, e.g. `08006`).
  `SqlPooledAccess.poisonsConnection` recognises it (the connection is discarded); `failureMessage` maps it to
  `"SQL execution failed"`; `fetchPooled` returns `Left("SQL execution failed")` for it, exactly as for a timeout today,
  never a named `SourceReadLimitException`.
- The deadline is checked again after each row (a cheap `System.nanoTime` comparison) so a read that is producing rows
  stops promptly at the deadline even without the timer.
- **One exit path for every deadline hit.** A deadline found by the per-row check does the same RUNNING to TIMED_OUT
  compare-and-set as the timer, and then D3's abort-first cleanup before `rs.close()`, exactly as a timer hit. This
  matters on MySQL: Connector/J's streaming `close()` drains the remaining rows, so a per-row exit that closed without
  aborting would lift the bound. D3's and D5's cleanup rule covers "any refusal or deadline".

**Tests.** A red spec against embedded PostgreSQL with an injected short deadline (the spec passes a smaller
`SqlReadTimeoutSeconds` through the reader's test seam, not a changed constant) and a lazily evaluated slow query whose
every 500-row batch finishes inside the deadline but whose total does not
(`select g, (select 1 from pg_sleep(0.001 + g * 0)) from generate_series(1, 6000) g`): the read fails with
"SQL execution failed" at roughly the deadline, not after completing, and the pooled connection is discarded. A second red spec proves the scheduled abort ON ITS OWN: a later fetch stalls past
the deadline so only the timer can end it
(`select g, (select 1 from pg_sleep(case when g = 501 then 15 else 0 end)) from generate_series(1, 1000) g`, fetch size
500, injected deadline 2 s): the read fails with "SQL execution failed" at about 2 s, well under the 15 s stall, and the
connection is discarded (design-gate round 6 probe: with the per-row check only the stall ran 15.02 s; with the abort it
stopped at 2.00 s). A third spec pins the per-row exit path: after a per-row deadline exit against embedded
PostgreSQL the connection is aborted (`isClosed`) before the result is closed, or a fake-connection unit test records
abort-before-close order. A race spec: a read finishing right at the deadline either succeeds with its connection kept
or fails with it discarded, never both. `fetchPooled` returns `Left("SQL execution failed")` on a deadline (asserted).
Mutations in task 2.2: "drop the scheduled abort, keep the per-row check" (the stalled-fetch spec goes red) and "drop
the per-row check" (the steady slow-stream spec goes red). Task 1.3 adds the check on MariaDB with a row stalled
mid-stream (`IF(seq = 101, SLEEP(15), 0)` over a sequence), wall time measured through the cleanup, with a STOP if the
bound does not hold.

### D3. MySQL: row-by-row streaming, and a client `maxAllowedPacket` below 16 MiB

- `stmt.setFetchSize(Integer.MIN_VALUE)` on MySQL (Connector/J's documented row-by-row streaming for a forward-only,
  read-only statement), so the driver holds one row at a time. `setMaxRows` still applies.
- The connection property `maxAllowedPacket = SqlMaxRowBytes` with `SqlMaxRowBytes = 8 MiB` (must be below
  16 MiB - 1 for the multi-packet argument in Context to hold; asserted in a unit test of the constant).
- **Cleanup after a refusal (both dialects): abort the connection before closing the result.** The row loop's
  `finally Try(rs.close())` must NOT run first on a refused read: on a Connector/J streaming result `close()` drains the
  rest of the result off the socket (after `CJPacketTooBigException` the unread payload would be read as packet
  headers; after a D4 budget stop, up to the remaining rows of a 25,000-row result). So on any refusal or deadline (D2a) the read
  calls `conn.abort(<a direct executor>)` first, which closes the socket, and only then lets `rs.close()`,
  `stmt.close()` and the pool's release run as no-ops against a closed connection. The connection is never reused
  (D5). On PostgreSQL the driver has already closed the connection on a `maxResultBuffer` refusal; abort is then a
  no-op, and on a D4 budget stop it avoids closing a portal over a connection about to be discarded anyway.
- Task 1.3 proves against a real MariaDB server (installed: `/usr/bin/mariadbd`, `mariadb-install-db`), started in a
  scratch data directory under the main checkout's `.concertino/scratch/HEL-1963/` on a private port and stopped by its
  exact PID afterwards, that (a) a row with one 20 MiB `LONGTEXT` value is refused with `CJPacketTooBigException` (or
  the SQLException wrapping it) without allocating it, with the server's `max_allowed_packet` at 64 MiB; (b) a 7 MiB
  value reads normally; (c) the PRODUCTION cleanup sequence (abort, then `rs.close`, `stmt.close`, rollback, close),
  run after (a) and after a D4-style early stop at row 100 of a 25,000-row result of 4 KiB rows, completes with wall
  time and heap growth recorded. This is one-off evidence, committed as `.txt`; CI has no MySQL server, so CI covers
  MySQL through the existing fake-connection specs plus unit tests that the mysql properties carry the value and the
  fetch size is `Integer.MIN_VALUE`.
- **Stop rules:** if (a) fails (the server value wins, or the driver allocates first), or if (c) takes over 2 s or grows
  the heap by more than 2 x `SqlMaxRowBytes` for either refusal, STOP and report to the orchestrator with the evidence;
  do not ship a MySQL bound that is not proven. The orchestrator will escalate (likely options: ship PostgreSQL-only
  with MySQL named as a gap, or refuse MySQL values by another proven means).
- Unlike PostgreSQL, MySQL's cap is per row (8 MiB), not per batch, because the driver holds one row.

### D4. A running estimate of the read's heap, refused at the budget

`queryRows` keeps `est` = the estimated heap of the rows kept so far. For each row read, it adds the row's estimate,
and if `est + driverReserve > SqlReadBudgetBytes` it stops reading at once and fails with the budget message. The
already-kept rows are dropped with the failure.

- `driverReserve` is the most the driver can hold at once: `SqlFetchBufferBytes` on PostgreSQL (per batch),
  `SqlMaxRowBytes` on MySQL (one row).
- Row estimate: `SqlRowOverheadBytes + sum over columns of a value price`: `SqlValueOverheadBytes + SqlBytesPerChar x
  length` for a string value (`length` = `String.length`, UTF-16 units); `SqlNumberBytes` for a number (the read builds
  `JsNumber(BigDecimal(v))`, `SqlConnectorDriver.scala:213-215`, far heavier than a shared `JsNull`); and
  `SqlValueOverheadBytes` for a boolean or null. Column labels are not charged per row (task 1 confirms pgjdbc and
  Connector/J return the same label instance per row, or charges them if not).
- Coefficients are fitted as an UPPER bound, HEL-1961 D2's method, against the FULL-PATH peak (D1): the read through
  `fetchPooled`, then a faithful reproduction of the engine's conversion (the spec calls the public
  `JsonFlattener.detectMapPaths` and `PipelineRowJson.jsRowToRow` exactly as `InProcessPipelineEngine.scala:840-842`
  does, holding the JSON rows live until the frame is built; it does not edit the engine). Two conditions, both over
  every measured admitted shape (D6: R1-R8, B1, B2):
  1. the row estimate ALONE (no reserve) is at least 1.10 x (full-path peak minus the driver-batch bytes of that
     shape), so the constant reserve cannot hide an undercounted per-value overhead on a small shape. A shape's
     driver-batch bytes are computed one way for every shape: the largest batch the read actually received (rows in
     that batch, from task 1.2's instrumentation of batch sizes) x the shape's average DataRow wire bytes (computed from
     the generated data: the sum of the encoded value lengths plus pgjdbc's per-row and per-column framing), and never
     more than `SqlFetchBufferBytes`;
  2. `estimate + driverReserve` is at least 1.10 x the full-path peak.
  Among coefficients satisfying both, choose the smallest `SqlBytesPerChar` first (a string-heavy read is the case the
  budget is about), then the smallest overheads. Starting point: `SqlBytesPerChar = 2` (UTF-16 worst case; compact
  Latin-1 strings use 1).
- **Which path the fit is decided on.** Main's path has no fetch size, so pgjdbc holds every DataRow of the whole result
  while the rows are built; a BEFORE peak includes a copy of the wire bytes the shipped read never holds. So task 1.4's
  fit and B1/B2 measurements on main's path are PROVISIONAL (used to choose starting coefficients and size B1/B2; no
  STOP on them). The AUTHORITATIVE fit, B1/B2 and their over-variants are measured on the shipped read path after
  implementation (task 5.1), and the STOP rule applies to those AFTER numbers. If the AFTER fit changes a coefficient,
  the constant changes in its one definition and the specs that depend on it are re-run.
- The check runs after each row's values are read but before the row is appended, so the overshoot past the budget is
  at most one row, which is itself bounded by D2/D3. Proof obligation (task 3): a read whose total would be several
  times the budget is refused with the measured in-read peak at or below 192 MB.
- **MySQL rests on inference, made evidence once.** CI has no MySQL server, so the per-read budget on MySQL rests on
  the same JsValue construction as PostgreSQL with a smaller reserve (`SqlMaxRowBytes`). Task 1.3 turns that into
  evidence once: one B1-sized MySQL read (and the B1-over variant) on the MariaDB server, with its full-path peak, in the
  transcript and measurements.md.
- Every limit and coefficient ends up in `SourceReadLimits` (`SqlFetchRows`, `SqlReadTimeoutSeconds`, `SqlFetchBufferBytes`, `SqlMaxRowBytes`,
  `SqlReadBudgetMb`/`SqlReadBudgetBytes`, the four coefficients, an `estimateSqlRowBytes` function and the message
  builders/prefixes of D5). No literal at a call site.
- **Interim holder until HEL-1961 merges.** `SourceReadLimits.scala` is a HEL-1961 file (C8). Tasks 3.x put these
  definitions, verbatim, in a new package-private object `SqlReadLimits` in
  `backend/src/main/scala/com/helio/domain/connectors/SqlReadLimits.scala`, which every SQL call site and spec reads,
  so 3.x compile and go green on their own. Task 4.2 (after the merge) moves the definitions into `SourceReadLimits`
  unchanged, deletes `SqlReadLimits.scala`, repoints the call sites, and shows with a grep that no `SqlReadLimits`
  reference and no numeric literal for these limits remains outside `SourceReadLimits`.

### D5. Messages, failure mapping and the connection after a refusal

- **Three curated messages**, one per limit, each true for the case that triggers it (built from the constants,
  recognised by fixed prefix, never by equality with an interpolated constant):
  - PostgreSQL fetch limit (per batch): `The query's rows are too large to read in batches within <N> MiB; select
    fewer or narrower columns (for example, leave out large text, json or binary columns)`;
  - MySQL fetch limit (per row): `A row of the query result is larger than the <N> MiB a SQL source can read at once;
    select fewer or narrower columns (for example, leave out large text, json or binary columns)`;
  - per-read budget: `The query result is larger than the <N> MB a SQL source read may hold; select fewer rows or
    narrower columns, or lower the source's row cap`.
  None carries a value, a query fragment or a driver message.
- **Where the source is named.** A refusal is raised inside the driver as a new `SqlReadLimitException(curatedMessage)`.
  - `fetchPooled` (the engine's only SQL entry point: runs, dry runs, the source sample) turns it into a FAILED future
    of `SourceReadLimitException(s"""Source "${s.name}": $msg""")` (the existing class, already surfaced by
    `PipelineRunTerminalWrites.scala:107`, `PipelineRunSupport.scala:39`, `SourceSampleService.scala:148`), instead of
    a `Left`. The engine's SQL arm (`:837-838`) passes a failed future through unchanged, so no engine edit is needed.
    After HEL-1961 merges (task 4.2) the naming uses `SourceReadLimits.forSource`, and `isLimitError` recognises the
    three prefixes so `forSource` applies the name (and so the REST-style recognition is consistent).
  - Every other entry point (`execute`, `executePooled`, `inferSchema`, `inferSchemaPooled`, `fetch`) maps it through
    `failureMessage` to a `Left(curatedMessage)`; their callers (refresh, preview, inference, create, proposal analyze)
    show it as they show any SQL error today, without the source name. No edit to `SourceService.scala` or
    `PipelineProposalAnalyze.scala`.
- **Plumbing.** `runGuarded` today collapses every failure to a `String` through `failureMessage`. It gains an internal
  variant that keeps the `Throwable` (`Either[Throwable, ...]`); `fetchPooled` uses it and turns a
  `SqlReadLimitException` into the failed `SourceReadLimitException` future, every other failure into today's
  `Left(failureMessage(e))`; the existing entry points map through `failureMessage` exactly as today. No string-prefix
  recognition inside the driver.
- **Detection.** The D4 budget stop throws `SqlReadLimitException` directly. A driver refusal is mapped to it wherever
  the read observes it: in `executeQuery()` (with a fetch size pgjdbc receives the first batch there, so a refusal in
  the first batch surfaces from `executeQuery`) or in `rs.next()`. The mapping keys: Connector/J `CJPacketTooBigException`/`PacketTooBigException` anywhere in the
  cause chain; for pgjdbc, a `PSQLException` with SQLSTATE `08S01` whose message or cause shows the `maxResultBuffer`
  refusal. Because `08S01` is also a plain communication failure, the detection must distinguish the two: a red test
  drops a connection mid-read (e.g. `pg_terminate_backend` from a second session) and asserts the result is the
  generic "SQL execution failed", NOT the fetch-limit message. Message matching on pgjdbc's text is allowed only with
  the test pinning the JVM locale assumption (pgjdbc translates through `GT.tr`); the executor records which key it
  chose and why. Keys are pinned by tests against the real driver exception (PostgreSQL in CI, MariaDB in 1.3), never a
  hand-built one, so a driver upgrade that changes them fails a test.
- **The connection is discarded after any refusal or deadline, without draining.** The read aborts the connection first (D3's
  cleanup order), then closes the result and statement. `SqlPooledAccess.poisonsConnection` also returns true for
  `SqlReadLimitException`, so `release` closes the connection instead of resetting it (pgjdbc's own refusal already
  carries class 08 and closes the connection; the new rule covers the D4 stop and MySQL). Tests: after each refusal
  on a pooled PostgreSQL source the refused connection is closed and the next read of the same source succeeds on a
  fresh one.

### D6. Measured shapes (before and after)

A new `SqlReadHeapSpec` (embedded PostgreSQL, same measuring method as `LargeReadHeapSpec`, which stays under 400
lines and is not grown; split into a support file if it would pass ~400) records, before any production change
(BEFORE column on main's code path) and after. Every shape is measured twice: the row-loop peak (through the driver
read) and the FULL-PATH peak (the driver read, then the engine conversion reproduced as in D4). Data is generated
deterministically (fixed seeds), so a shape is the same table on every run. The BEFORE runs of shapes that may
exhaust the 3 GiB test fork (W1, W2, W4, W5) and every heap measurement run only when an env flag is set (mirroring
`LargeReadHeapSpec`'s `HELIO_HEAP_EVIDENCE_PATH`), never in the default CI suite; the default suite keeps the
behavioural assertions (refusals, identity digests, B1 admitted).

- W1 the ticket's worst case: 25,001 rows x 1 `text` column of 64 KiB each (1.6 GB of text; expected BEFORE: OOM or
  near the 3 GiB test heap, recorded as such, AFTER: refused at or below 192 MB);
- W2 25,001 rows x 10 `text` columns of 2 KiB each (500 MB; BEFORE large, AFTER refused within budget);
- W3 one row with a single 100 MiB `text` value (AFTER: refused before allocation, heap growth well under 100 MB);
- W4 1,001 rows x 1 `bytea` of 1 MiB (default row cap; AFTER refused within budget);
- W5 25,001 rows x 1 `jsonb` document of 8 KiB;
- R1 the HEL-1012 S4 shape (25,001 rows x 10 cols x 20 chars, 43.4 MB baseline);
- R2 25,001 rows of a typical wide business table (20 columns: ints, numerics, booleans, timestamps, 5 short and
  2 medium text columns of about 200 chars);
- R3 25,001 rows x 3 columns including a `text` description of about 1 KiB;
- R4 1,000 rows (default cap) x 30 mixed columns;
- R5 a `json` column of about 2 KiB per row at 25,001 rows;
- R6 growing width (admitted): 5,000 rows of `jsonb`/`text` whose width rises from 6 KiB to 12 KiB with the
  `ORDER BY` key (every 500-row batch under 6 MiB);
- R7 narrow then wide (admitted): 100 rows of 100 B, then 5,900 rows of 8 KiB (about 48 MB; the shape adaptive fetch
  refused in round 4);
- R8 medium documents (admitted): 2,000 rows of 32 KiB `jsonb` (16 MiB per batch);
- W6 the PostgreSQL per-batch case: 500 rows x 1 `text` of 70 KiB (about 35 MB total, within the budget; no single row
  near 32 MiB; AFTER refused with
  the PostgreSQL batch message);
- B1 the boundary: the largest read the budget admits, rows of `text` sized so `estimate + driverReserve` lands just
  under 192 MB at 25,000 rows (and a second B1 variant just over it, which must be refused). B1 is the char-dominated
  "worst case after" for AC2;
- B2 the overhead-dominated boundary: 25,000 rows of many narrow columns, mostly `numeric`/`double precision` with some
  short `text` (expect roughly 30-50 numeric columns plus a few short text ones: a numeric value costs `JsNumber` +
  `BigDecimal` + its `BigInteger`/`MathContext` plus a map entry, very roughly 100-150 B), sized from the fitted
  estimate so it lands just under 192 MB,
  plus a B2-over variant that must be refused. B1 and B2 together are the numbers the 192 MB claim rests on.

For each: rows read, columns, value sizes, BEFORE and AFTER row-loop and full-path peaks and post-read reading in MB,
the estimate (D4) and whether it was admitted.

**Identity check for R shapes (what "unchanged" compares against).** Task 1.1, on main's code path, records for every
R shape a SHA-256 digest of the rows the driver returns (each row's `compactPrint` with keys sorted, rows in query
order, the query having an `ORDER BY`), and the digests are committed into measurements.md and as literals in the
spec. AFTER, the same spec computes the digest through the production path and asserts equality with the recorded
literal. A digest that changes is a finding, never re-recorded to make the spec pass.

**Decision rule (applied to the AFTER numbers, task 5.1; D4 explains why BEFORE-path fits are provisional):** every R
shape, B1 and B2 must be admitted (R with an unchanged digest); B1's and B2's full-path peaks must be at or below
192 MB; both D4 fit conditions must hold on the AFTER peaks; the B1-over and B2-over variants and every W shape must be
refused with the full-path peak at or below 192 MB; and W3 must show heap growth well under its 100 MiB value. If an R
shape's estimate exceeds the budget, or B1, B2 or a W shape cannot be held under 192 MB with the D2/D3 limits, STOP and
report with the numbers; do not move the budget or loosen the coefficients' 1.10 margin to make it fit.

measurements.md's statement of the shapes tested (AC3) names the D2 trade-off plainly: a 500-row table of 70 KiB
documents (about 35 MB, W6) is refused on PostgreSQL by the per-batch limit although its total would fit the budget. Results and the fitted
coefficients go into `measurements.md` in this change dir, in HEL-1012's format. Heap runs: `nice -n 19`, one
measurement JVM at a time, `-J-Xmx3g`, single repeat plus a re-run of any shape within 10% of a decision boundary.

### D7. Per-instance bound: stated, not built

This change bounds each SQL read to 192 MB. It does not bound how many SQL reads run at once on one instance. Today
that is unbounded for every source kind (HEL-1961 D6 names it, for the rows a read keeps): concurrent runs are capped
per user (`PIPELINE_RUN_MAX_CONCURRENT`), not per instance. Joining HEL-1012's single opt-in permit was considered and
rejected: it would serialise every SQL read above 1,000 rows with every opt-in REST read across all tenants, a new
busy-failure mode for workloads that work today, for a bound that still says nothing about default-cap reads. Joining
HEL-1961's pools was rejected: they price REST pages (body bytes and a JSON parse estimate), and a SQL read has no
body to reserve before it starts. The residual is stated in measurements.md and CLAUDE.md, and, if HEL-1961's
instance-level follow-up does not already cover SQL, raised as a follow-up triage at Delivery.

### D8. Sequencing with HEL-1961, and files

- Tasks 1-2 (measurement BEFORE, MySQL/PostgreSQL driver probes, red tests) touch no HEL-1961 file.
- The SQL driver work is in `domain/connectors/`: `SqlConnectorDriver.scala` (properties, fetch size, failure
  mapping) and a NEW `SqlRowReader.scala` holding the row loop and the running estimate, extracted from `queryRows` so
  `SqlConnectorDriver.scala` (346 lines) does not pass ~400; a NEW interim `SqlReadLimits.scala` (D4, deleted in 4.2);
  `SqlPooledAccess.scala` (`poisonsConnection`). `SqlReadLimitException` lives next to the row reader.
- Tasks 1-3 are complete, green and committed with no HEL-1961 file touched (constants in `SqlReadLimits`).
- `SourceReadLimits.scala` (constants moved in, messages, `isLimitError`) and CLAUDE.md are HEL-1961 files. They are
  edited only in tasks 4-5, after HEL-1961 has merged to main and main has been merged into this branch (a merge,
  never a cherry-pick). If the executor reaches task 4.1 and HEL-1961 has not merged, it stops and reports so the
  orchestrator can raise a raise-only blocker and park.
- Never touched: `DataSourceService.scala`, `SourceService.scala`, `ContentSourceSupport.scala`,
  `PipelineProposalAnalyze.scala` and the rest of `services/pipelines/*`, the engine files (the spec calls the engine's
  public `JsonFlattener`/`PipelineRowJson` helpers but edits nothing), workspace/insight services.

## Risks / Trade-offs

- [pgjdbc per-batch refusal of a read that would fit overall] → D2's stated trade-off; measured against D6's R shapes.
- [Connector/J ignores the client `maxAllowedPacket` for receives] → D3 stop rule; no unproven MySQL claim ships.
- [An estimate below reality lets a read pass 192 MB] → the 1.10 x upper-bound fit over every measured shape and the
  W-shape peak checks; the estimate errs high (UTF-16 for every char).
- [A cursor fetch is slower than one round trip] → D2's cost model, a fixed 500-row batch, and the 10 ms delaying-proxy
  timing of R1/R2 (tasks 1.1 and 5.1) with a STOP at more than 1.0 s added.
- [Closing a poisoned pooled connection costs a reconnect] → only on a refused read, which is rare by construction.

## Migration Plan

None: no schema, config or API change. Takes effect on the next release.

## Open Questions

None for the owner. D2's per-batch semantics (already measured at the design gate) and D3's MySQL behaviour are
re-measured in task 1, each with a stop rule.
