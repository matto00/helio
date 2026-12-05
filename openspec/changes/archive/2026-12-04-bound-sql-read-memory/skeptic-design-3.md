## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (planning artifacts untracked in the change dir). Sibling
`origin/bug/bound-default-rest-read-heap/HEL-1961` c67d9937ba36b39af0fc136ea85706dc8a6839e1, PR #1370 `OPEN`
(`gh pr view 1370 --json state,headRefOid`).

### Round-2 change requests and notes: status

| Item | Status | Evidence |
|------|--------|----------|
| CR 1: AFTER-path boundary proof | Addressed | D4 "Which path the fit is decided on" marks 1.4's fit and B1/B2 as PROVISIONAL with no STOP; 5.1 re-fits on the AFTER peaks; 5.1's verify line now lists B1/B2 admitted at or below 192 MB, B1-over/B2-over refused, and both fit conditions. The D6 decision rule is applied to AFTER numbers. |
| CR 2: overhead-dominated boundary | Addressed (both options taken) | B2 / B2-over added to D6. D4 condition 1 requires the estimate alone to be at least 1.10 x (peak minus driver-batch bytes), so the reserve cannot absorb the fit. Numbers get their own `SqlNumberBytes`, which matches `SqlConnectorDriver.scala:213-215` (`JsNumber(BigDecimal(rs.getDouble(i)))`). |
| Note: detection in `executeQuery` | Addressed | D5 "Detection" names `executeQuery()` and `rs.next()`. |
| Note: typed error plumbing | Addressed | D5 "Plumbing": internal `runGuarded` variant that keeps the `Throwable`, no prefix recognition in the driver. |
| Note: 1.3 heap sampling method | Addressed | Task 1.3 requires `LargeReadHeapSpec`'s method, stated in the transcript. |
| Note: name the 400 KiB x 100-row trade-off | Addressed | D6, last paragraph; task 5.1. |

### What I verified afresh (with evidence)

- **Choke point and entry points.** `SqlConnectorDriver.scala` on HEAD: `execute` and `executePooled` both run
  `runGuarded` → `queryRows` (`:184-235`). `queryRows` calls `prepareStatement`, `setQueryTimeout(30)` and
  `setMaxRows`, and sets no fetch size. `inferSchemaPooled`, `fetchPooled`, `inferSchema(config, ...)` and `fetch` are
  thin wrappers. The only other `executeQuery` calls in `domain/connectors` are fixed probes (`SqlConnectionProbe`
  `SELECT 1`, `SqlSessionMode`, `SqlReadOnlyTxn` flag reads), not the user's query. D2/D3 therefore cover every SQL
  read.
- **Pooled connections get the new properties.** `SqlPoolRegistry.scala:27`: the default `opener` is
  `SqlConnectorDriver.connect`, which passes `connectionProperties(config)` (`:150`). So `maxResultBuffer` and
  `maxAllowedPacket` set in `connectionProperties` apply on both paths, as D2 states.
- **Engine arm unchanged on the sibling.** `InProcessPipelineEngine.scala:836-843` on HEAD and on HEL-1961's head are
  identical: `withRowCap` → `fetchPooled(...).flatMap`. A failed future skips the `flatMap`, so D5's "no engine edit"
  holds. The full-path reproduction in D4 (`detectMapPaths` over `outcome.rows`, then `jsRowToRow` per row, while the
  JSON rows are live) matches `:841-842`.
- **Release path.** `SqlPooledAccess.giveBack` keeps a connection only if `poisonsConnection` is false and
  `SqlReadOnlyTxn.end` + `reset` succeed. `SqlReadOnlyTxn.end` is a `Try(rollback)`. D5's planned `poisonsConnection`
  rule plus abort-first is consistent with this code.
- **MySQL coverage by inference.** Connector/J builds the same `String` / `BigDecimal` values as pgjdbc into the same
  `Map[String, JsValue]`, and its driver reserve (8 MiB) is smaller than PostgreSQL's (32 MiB). With D4 condition 1,
  a MySQL read admitted at `est <= 184 MB` has a peak of at most about `est / 1.10 + 8 MiB`, which is about 175 MB.
  This holds as long as kept-row heap does not depend on the driver. The design never states this inference (see
  notes).
- **pgjdbc fetches cost one round trip per batch.** `qei.javap.txt` (the main checkout's
  `.concertino/scratch/HEL-1963/`), `QueryExecutorImpl.fetch(ResultCursor, ResultHandler, int, boolean)`:
  `sendExecute` → `sendSync` → `PGStream.flush` → `processResults`. Each batch is one synchronous Execute/Sync
  exchange. pgjdbc 42.7.13 also has `adaptiveFetch`, `adaptiveFetchMinimum` and `adaptiveFetchMaximum` (`PGProperty`
  strings in the jar). With these, the driver sizes the fetch from `maxResultBuffer` and the largest row seen.
- **The latency mitigation exists only in prose.** `grep -n -i "wall\|round trip\|latency"` over
  design/tasks/spec: the only hits are design.md:296-297 (Risks: "task 1 records R1 wall time before and after and
  reports any slowdown over 2x") and 1.3's MariaDB cleanup timing. No task in tasks.md records R1 wall time, and the
  Risks row has no consequence beyond "reports". See CR 1.

### Verdict: REFUTE

### Change Requests

1. **Measure the round-trip cost of streaming on a realistic link, and carry the measurement into tasks (design
   Risks row 4, D2, tasks 1.1 / 5.1, AC3).**
   - **The cost.** D2 makes every PostgreSQL read fetch `SqlFetchRows = 100` rows per synchronous round trip
     (verified above). A 25,000-row read becomes 250 sequential round trips, where today it is one streamed response.
     Prod reads a customer database from Cloud Run over the network. At 10 ms RTT that adds about 2.5 s to every
     25,000-row read. At 50 ms it adds about 12.5 s. Every scheduled or auto-run read of a realistic table pays this,
     even though nothing near the budget is involved.
   - **The mitigation only exists in prose, and it is blind to the cost.** It is written in design.md:296-297 but in
     no task. It would also be measured against embedded PostgreSQL on loopback (RTT about 0), so it cannot see the
     cost, and a 2x slowdown that is only "reported" has no stop or decision attached. Under the gate's criteria,
     that is a design promise the tasks do not carry, with no acceptance signal.
   Required:
   - (a) In D2, state the cost model: `ceil(rows / SqlFetchRows)` round trips. Give the added time at stated RTTs
     (for example 1, 10 and 50 ms) for 1,000 and 25,000 rows.
   - (b) Choose `SqlFetchRows` (or pgjdbc's `adaptiveFetch` bounded by `maxResultBuffer`, whose interaction with the
     per-batch refusal and the D4 `driverReserve` must then be stated) with that cost and D2's per-batch trade-off in
     view. Record the reason.
   - (c) Add the measurement to tasks: R1 and R2 wall time BEFORE (task 1.1) and AFTER (task 5.1), either through an
     injected per-round-trip delay (a delaying TCP proxy in front of embedded PostgreSQL, or an equivalent the
     executor names), or as the computed round-trip count x the stated RTTs next to the loopback numbers.
   - (d) Give the result a decision: a threshold that is a STOP or an escalation, not "reports".

### Non-blocking notes

- **Define "measured driver-batch bytes"** in D4 condition 1. Say how it is obtained per shape, for example
  `min(SqlFetchRows, rows) x` the shape's average DataRow wire bytes, computed from the generated data or from the
  1.2 instrumentation. Otherwise each shape can get a different subtraction.
- **B2's example sizing is off by several times.** A numeric value costs `JsNumber` + `BigDecimal` + its
  `BigInteger`/`MathContext`, plus a map entry. That is very roughly 100-150 B, and 180 values per row x 25,000 rows
  is several hundred MB. Expect B2 at roughly 30-50 numeric columns. The design already says "sized so the estimate
  lands just under 192 MB", which governs. Drop or correct the "150 numeric and 30 short-text" example so the
  executor does not start from it.
- **State the MySQL budget inference** in D4 or measurements.md. MySQL's per-read budget is not measured (CI has no
  MySQL, and 1.3 measures only cleanup). It rests on D4 condition 1 transferring from pgjdbc to Connector/J: same
  JsValue construction, with a smaller reserve. If 1.3's MariaDB server is already up, one B1-sized MySQL read with
  its heap peak would turn that inference into evidence cheaply.
- **The spec's first requirement says "before that row is allocated".** For a PostgreSQL batch refusal, the earlier
  rows of the batch are already allocated, within `maxResultBuffer`. The scenarios are accurate. The requirement
  sentence could say "before the row or batch that crosses the limit is allocated".

### Gate-defect check (CON-160)

No report I drilled into discloses unsound evidence mtimes, and nothing here rests on mtime ordering. Each claim cites
file:line, a bytecode listing or a grep.
