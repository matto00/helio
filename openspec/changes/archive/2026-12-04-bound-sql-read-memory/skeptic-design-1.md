## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (planning artifacts untracked in the change dir). Sibling head:
`origin/bug/bound-default-rest-read-heap/HEL-1961` c67d9937b (PR #1370, state OPEN per `gh pr view 1370`).

### What I verified (with evidence)

- **Choke point holds.** `SqlConnectorDriver.scala:185-236`: `execute` and `executePooled` both go through `runGuarded` -> `queryRows`;
  `queryRows` sets `setQueryTimeout(30)` + `setMaxRows`, no fetch size, `getString` for non-numeric/boolean columns. The pool opens
  connections via `SqlPoolRegistry.scala:27` -> `SqlConnectorDriver.connect` -> `connectionProperties`, so a property set there reaches
  pooled connections (design claim correct). Only postgresql is pooled (`executePooled:268`).
- **Autocommit off:** `SqlReadOnlyTxn.begin` (`:27-31`) calls `setAutoCommit(false)` before the query. Correct.
- **pgjdbc 42.7.13 bytecode:** `PGStream.receiveTupleV3` calls `increaseByteCounter(size)` (offset 34) before the per-column
  `newarray byte` (offset 67). Confirmed. The only `clearResultBufferCount` call site in the whole jar is
  `QueryExecutorImpl` offset 1860 (after ReadyForQuery, simple-query branch), which made the per-batch question look worse than the
  design says. So I measured it directly against the lane DB (`helio_hel1963`), probes in
  `/home/matt/Development/helio/.concertino/scratch/HEL-1963/skeptic/Probe{2,3}.java`, `maxResultBuffer=4 MiB`, 1 MiB rows:
  - `10x1MiB fetch=1 ok`, `fetch=3 ok`, `fetch=5 FAILED state=08S01 ... Received: 5242880; Current limit: 4194304` -> the counter is
    **per fetch batch** (D2's primary branch holds).
  - five sequential 3 MiB queries on one connection, fetch 0 and fetch 2: all ok -> not cumulative across queries.
  - `6MiB-single fetch=1 FAILED state=08S01` -> a single oversized row is refused.
  - after a refusal the **driver closes the connection itself** (`isClosed=true`, next statement `08003`). SQLSTATE `08S01` is
    class 08, which `SqlPooledAccess.poisonsConnection` (`:85-93`) already treats as poisoning if the SQLException stays in the
    cause chain.
- **Connector/J 8.3.0 bytecode:** `SimplePacketReader.readHeader` compares the header length to `maxAllowedPacket` and throws
  `CJPacketTooBigException` before the payload is read (confirmed in `mysqlspr.javap.txt`); `MultiPacketReader` uses 16777215.
  I also disassembled `NativeProtocol.initServerSession` (`skeptic/nativeprotocol.javap.txt:5200-5234`): the server's
  `max_allowed_packet` overwrites the client property only when the client value was **not explicitly set** or the server value
  is **smaller**. So an explicitly set 8 MiB client value is kept when the server advertises 64 MiB. The question the design says
  bytecode did not settle is settled in the design's favour. Task 1.3 is still worth running, and the stop rule is adequate.
  MariaDB is installed locally (`/usr/bin/mariadbd`, `mariadb-install-db`), so task 1.3 is feasible.
- **Engine claim is FALSE (blocking).** The design says "`InProcessPipelineEngine.scala:820` turns any root read error that
  `isLimitError` recognises into a `SourceReadLimitException` ... adding the SQL messages to `isLimitError` is the only engine-side
  change". Line 820 is the **REST** arm. The SQL arm (`InProcessPipelineEngine.scala:836-838`, identical on main and on HEL-1961's
  head) is `case Left(err) => Future.failed(new IllegalArgumentException(err))`. It never calls `isLimitError`.
  `PipelineRunTerminalWrites.scala:105-109` and `PipelineRunSupport.scala:39` map an `IllegalArgumentException` to
  "Pipeline execution failed". As planned, a SQL budget refusal in a run is reported as the generic failure, contradicting spec
  scenario "A pipeline run reports the source limit" and task 4.2's acceptance check. Fixing it means editing the engine, which the
  driver brief and C8 forbid without parking and reporting first. The design never plans for this.
- **Non-engine paths do not name the source.** `SourceService.refreshSql:407-413` and `previewSql:450-456` pass the driver's `err`
  through unchanged (`BadGateway(err)`), and create/infer use `SqlConnectorDriver.inferSchema` the same way. The spec's first
  requirement ("The refusal SHALL be a curated message that names the source and the limit" on every path including preview,
  refresh, inference and create) cannot be met without touching `SourceService.scala`, which is forbidden.
- **D5 fetch-limit message is wrong for the PostgreSQL semantics I measured.** The pgjdbc limit is per batch of `SqlFetchRows`
  (100) rows. A batch of 100 rows of 400 KiB each trips it although no row is anywhere near 32 MiB, yet the planned message says
  "A row of the query result is larger than the <N> MiB a SQL source can read at once". That is a false statement to the user.
- **MySQL cleanup after a refusal is unplanned.** `queryRows`' `finally Try(rs.close())` runs before the connection is discarded.
  On a Connector/J streaming result, `close()` drains the rest of the result. After a `CJPacketTooBigException` the oversized packet's
  payload is still unread in the socket (readHeader threw before reading it), so a drain reads payload bytes as packet headers. After
  a D4 budget refusal the drain reads up to the remaining rows of a 25,000-row result. D5 says the connection is "discarded", but
  the drain happens first. Task 1.3(c) ("a streaming read closed early does not hang") does not specifically cover the
  post-refusal cleanup sequence the production code will run.
- **Sequencing makes tasks 3.x unverifiable as written.** D8 says the executor writes code "against the constant names this design
  fixes" and does not commit `SourceReadLimits.scala` edits until HEL-1961 merges. But 3.1-3.3 each say "Verify: 2.1 specs green",
  and code that references `SourceReadLimits.SqlReadBudgetBytes` etc. will not compile without those constants. The design does not
  say where the constants live until task 4.2.
- **"Worst case after" is never measured.** D6's decision rule checks that W shapes are refused (a refusal is cheap) and R shapes
  are admitted (all small). Nothing measures the worst read the budget admits: an estimate just under 192 MB. Its real peak
  includes the driver batch, the kept rows, then `outcomeOf`/`toRows` and, in a run, the engine's
  `outcome.rows.map(PipelineRowJson.jsRowToRow(...))` copy (`InProcessPipelineEngine.scala:840-842`) while the JsValue rows are still
  live. The AC is "A SQL read stays within a stated per-read heap budget ... never ends in an OOM". That needs a measured
  at-budget admitted shape, and the design must say what the 192 MB covers.
- **HEL-1961 composition.** HEL-1961's `SourceReadLimits` (head) sets `DefaultReadBudgetMb = 384` (25% of 1,536 MB) for REST pages,
  keeps `RunLimits` at 192 MB per run (RunLimits doc comment on the head), and its design D6 names the rows a read keeps as a
  per-instance residual for every source kind, SQL included, raised as a follow-up at Delivery. D7's statement is consistent with
  that. The SQL constants are new and do not collide with HEL-1961's names. D1's 192 MB is defensible: the ticket names it and it
  matches RunLimits. But its stated reason, that the PR "could reach prod before HEL-1961's memory change", cannot happen under D8,
  which makes this PR wait for HEL-1961's merge. See the notes.
- **Baseline:** HEL-1012 S4 (43.4 MB) was measured on an in-memory synthetic `Seq[Map[String, JsValue]]` (`LargeReadHeapSpec.scala:142-152`),
  not through JDBC. Embedded PostgreSQL (`io.zonky.test embedded-postgres 2.0.7`, build.sbt:294) is available for the new spec.
- Scope and AC coverage are otherwise sound: AC1 is covered by D2-D5, AC2 by D6 and task 1.1/5.1, AC3 by R1-R5. No placeholders, no
  API/schema change needed.

### Verdict: REFUTE

### Change Requests

1. **Fix the false engine claim (design Context bullet "Limit errors reach users without touching the engine", D5, task 4.2, spec
   scenario "A pipeline run reports the source limit").** The SQL arm at `InProcessPipelineEngine.scala:836-838` does not consult
   `isLimitError`. Either (a) plan the one-line change to that arm (mirror line 820) as an explicitly gated step: per the driver brief
   "if one must be touched, park and report first", the executor stops and the orchestrator raises it before editing; or (b) drop the
   run-reporting scenario and say that SQL refusals surface as "Pipeline execution failed" in runs until a follow-up. Whichever is
   chosen, task 4.2's verify line must match it.
2. **Make the spec's "names the source" claim match what the plan delivers.** Refresh, preview, inference and create pass the
   driver message through `SourceService` unnamed (`SourceService.scala:407-413, 450-456, 249, 317`), and `SourceService.scala` is
   off-limits. Scope "names the source" to the paths that actually name it (runs once CR1 is resolved, the source sample via the
   engine), and state that the other paths show the curated message without the source name. Or plan the edit with the same
   park-and-report gate.
3. **Correct the fetch-limit message for per-batch semantics (D5).** I measured pgjdbc's `maxResultBuffer` as per fetch batch
   (`10x1MiB fetch=3 ok`, `fetch=5 FAILED`, limit 4 MiB). A 100-row batch can trip 32 MiB with no large row. The PostgreSQL message
   must be true in that case (for example "rows of the query result are too large to read in batches of 100 within 32 MiB; ..."),
   or use a separate message per dialect. MySQL's 8 MiB limit really is per row. Add a red spec for the many-medium-rows batch
   refusal, not only the single huge value.
4. **Specify the MySQL refusal cleanup order (D3/D5) and probe it.** The `finally Try(rs.close())` in the row loop drains a streaming
   result before the connection is discarded, on a stream that may be mid-packet after `CJPacketTooBigException`. Design how the
   refusal avoids the drain (for example `conn.abort(...)` or closing the socket before `rs.close()`, then never reusing it). Extend
   task 1.3 so that (a) and a D4-style early stop both run the production cleanup sequence (rs close, stmt close, rollback, close),
   with wall time and heap growth recorded. Add a stop rule if either takes longer than a stated bound or allocates more than a
   stated amount.
5. **Say where the SQL constants live before HEL-1961 merges (D8, tasks 3.1-3.3).** As written, tasks 3.x cannot compile or go green
   without `SourceReadLimits` edits that D8 forbids committing. Name the interim holder (for example a package-private
   `SqlReadLimits` object in `domain/connectors/`, moved verbatim into `SourceReadLimits` in 4.2 with a grep showing no residue), or
   state that 3.x verification happens only after 4.1. Do not leave it to the executor to choose.
6. **Measure the worst admitted read, and state what the 192 MB covers (D4/D6, AC1/AC2).** Add a boundary shape (B1: rows sized so
   the estimate lands just under the budget, for example 25,001 rows of text near the per-row limit). Measure its in-read peak AND
   its peak through the path a run actually takes (`fetchPooled` -> `outcomeOf` -> the engine's `jsRowToRow` copy, or a faithful
   reproduction in the spec). State in design and measurements.md whether the 192 MB bounds `queryRows` only or the whole source read.
   If the full path's peak at the boundary is well above 192 MB, the design must say so and either lower the budget or justify the gap
   against the ticket's "never ends in an OOM".
7. **Remove the ambiguity in D6's "byte-identical to BEFORE (compared in the spec)".** After implementation the BEFORE code path no
   longer exists. Say what the spec compares against (for example a reference read in the spec with no fetch size and no budget, or
   a digest recorded in task 1.1), so the R-shape identity check is real and not vacuous.

### Non-blocking notes

- D3's "NOT settled by bytecode" is settled: `NativeProtocol.initServerSession` keeps an explicitly set client `maxAllowedPacket`
  unless the server's is smaller. Cite it, and keep the 1.3 probe as confirmation.
- D2's per-result-set branch can be removed: per-batch semantics are measured (see above; probe sources in the scratch dir).
  Task 1.2 should still commit its own transcript.
- pgjdbc closes the connection itself on a `maxResultBuffer` refusal (SQLSTATE `08S01`, class 08), so the existing
  `poisonsConnection` already discards it if the wrapping keeps the SQLException as the cause. D5's new-type rule is harmless.
  Its stated reason ("leaves the stream mid-message") should be corrected.
- Detecting the refusal by the English prefix `Result set exceeded maxResultBuffer limit` depends on the locale, because pgjdbc
  translates through `GT.tr`. Prefer SQLSTATE `08S01` plus the configured property, or pin the JVM locale assumption in the test.
- D1: restate the reason for 192 MB. Under D8 this PR ships after HEL-1961, so "could reach prod before HEL-1961's memory change"
  cannot happen. 192 MB stands on the ticket's figure and on parity with RunLimits.
- R1 is not directly comparable to HEL-1012's 43.4 MB: that number was synthetic and non-JDBC. Note this in measurements.md.
- Run the BEFORE W1/W2 shapes (which may OOM a 3 GiB fork) behind an env flag, not in the default CI suite, so an OOM cannot take
  down a shared test fork.
