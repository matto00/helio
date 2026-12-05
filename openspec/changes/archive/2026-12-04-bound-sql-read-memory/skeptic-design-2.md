## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (planning artifacts untracked in the change dir). Sibling head:
`origin/bug/bound-default-rest-read-heap/HEL-1961` c67d9937ba36b39af0fc136ea85706dc8a6839e1, PR #1370 `state: OPEN`
(`gh pr view 1370`). Bytecode probes for this round are in the main checkout's `.concertino/scratch/HEL-1963/skeptic2/`
(`connimpl.txt`, `streaming.txt`, `pgconn.txt`).

### Round-1 change requests: status

| CR | Status | Evidence |
|----|--------|----------|
| 1 engine claim | Addressed, and the new claim is true | See "Engine path" below |
| 2 "names the source" scope | Addressed | Spec requirement 1 now scopes the naming to run, dry run and sample; refresh, preview, inference and create show the curated message without the name. D5 matches. |
| 3 per-batch message | Addressed | D5 has a separate PostgreSQL batch message that does not say "row"; spec scenario "Many medium rows in one PostgreSQL batch"; W6; red spec in 2.1 |
| 4 MySQL cleanup order | Addressed | D3 abort-first; 1.3(c) runs the production sequence after both refusals, with a 2 s / 2 x `SqlMaxRowBytes` stop rule. Bytecode below agrees. |
| 5 interim constants holder | Addressed | D4 "Interim holder", D8, tasks 2.1 / 3.x / 4.2 |
| 6 worst admitted read | **Partly addressed** | B1 and the full-path definition were added, but the B1 decision is measured on the wrong code path and covers only one shape family. See CR 1 and CR 2 below. |
| 7 identity check | Addressed | D6 records SHA-256 digests on main's path in 1.1 and commits them as literals in the spec. "Never re-recorded" is stated. |

### What I verified (with evidence)

- **Engine path (orchestrator question 1): true.** `InProcessPipelineEngine.scala:836-843`:
  `SqlConnectorDriver.fetchPooled(...).flatMap { case Left(err) => ...; case Right(outcome) => ... }`. A failed future
  skips `flatMap`'s function and passes through unchanged. `withRowCap` (`:223-224`) only wraps the call. Grep of
  `backend/src/main/scala` finds one `fetchPooled` caller, `:837`. Every read that reaches the engine goes through
  `loadRowsWithStats`: roots via `InProcessExecutionBackend.scala:55`, secondaries via `makeContext` `:871`, and the
  sample via `SourceSampleService.scala:128`. The surfacing sites exist: `PipelineRunTerminalWrites.scala:107`,
  `PipelineRunSupport.scala:39` and `SourceSampleService.scala:148`. A join/union/lookup secondary that is refused gets a
  `SourceReadLimitException`, which extends `IllegalArgumentException` (`SourceReadLimits.scala:102`).
  `StepExecutionException`'s factory (`InProcessPipelineEngine.scala:60`) keeps `iae.getMessage` as the reason, so the
  curated text survives there too. `SourceReadLimitException` lives in `domain.engine` on main, not in a HEL-1961-only
  file, and `domain/connectors` already imports `domain.engine` (`SqlConnectorDriver.scala:3`), so no new dependency
  direction is introduced. HEL-1961's `forSource` (head, `SourceReadLimits.scala:77-78`) produces exactly
  `Source "<name>": <err>`. The interim hand-built string in D5 is therefore byte-identical to what 4.2 switches to.
- **Other SQL paths.** `SourceService.scala:249,317,408,451`, `PipelineProposalAnalyze.scala:283` and
  `SourceConfigEditService.scala:115` (via `CreateSourceEnvelope` → `inferSchema`) all consume the `Left`-returning entry
  points. D5's split is complete.
- **Abort-first cleanup (orchestrator question 2): sound for both drivers and composes with release.**
  - Connector/J 8.3.0: `ConnectionImpl.abort(Executor)` runs `lambda$abort$2` → `abortInternal` →
    `NativeSession.forceClose` → `SocketConnection.forceClose` and then sets `isClosed`. With a direct executor this
    happens synchronously. `ResultsetRowsStreaming.close()` drains by calling `next()` in a loop, and its exception
    table catches only the `SET net_write_timeout` block (148-215) and `any` for the monitor exit. So after abort, the
    first `next()` fails on the closed socket and `close()` throws out, which `queryRows`' `Try(rs.close())` absorbs.
    No drain happens. Task 1.3(c) confirms this live.
  - pgjdbc 42.7.13: `PgConnection.abort` returns at once if `isClosed()`, which covers the driver's own
    `maxResultBuffer` close. Otherwise it runs `AbortCommand` through the executor.
  - Composition. Unpooled `execute`'s `finally` runs `SqlReadOnlyTxn.end` (a `Try(conn.rollback())`, never throws) and
    then `conn.close()`. Pooled `SqlPooledAccess.giveBack` keeps a connection only if `poisonsConnection` is false AND
    `SqlReadOnlyTxn.end` + `reset` succeed. `reset` on an aborted connection fails and returns false, and
    `closeQuietly` follows. So the connection is discarded even without the planned `poisonsConnection` rule, and the
    planned rule makes that explicit. The pool is the custom `SqlConnectionPool` over raw connections, with no Hikari
    proxy in between. Only PostgreSQL is pooled (`executePooled`), so MySQL always takes the unpooled path.
- **Interim holder (orchestrator question 3): compiles and verifies without HEL-1961 files.** Tasks 1-3 need
  `SqlReadLimits` (new), `SourceReadLimitException` (on main) and `SqlPooledAccess.scala` (not a HEL-1961 file). None of
  the C8 files is needed. 4.2 is a move plus a grep. One minor point: HEL-1961's `SourceReadLimits` has a
  `private val Mb`, so a moved definition that brings its own `Mb` must be reconciled. That is trivial and not
  blocking.
- **Per-batch semantics and the `08S01` ambiguity.** D2 and D5 now reflect round 1's measurement. D5 requires a
  `pg_terminate_backend` red spec, so a plain connection loss is not reported as a limit. Good.
- **B1 and the AC (orchestrator question 4): not yet sufficient.** See CR 1 and CR 2.

### Verdict: REFUTE

### Change Requests

1. **Measure B1 and the coefficient fit on the post-change read path, and make that a verify line after
   implementation (D4, D6, tasks 1.4 and 5.1, AC1, round-1 CR 6).** Task 1.4 sits in "1. Measure and probe (no
   production change)". It fits the coefficients against the full-path peaks 1.1 recorded on main's path, then
   measures B1 and applies the STOP rule "B1's full-path peak at or below 192 MB". On main's path there is no fetch
   size, so pgjdbc holds every DataRow `byte[][]` of the whole result while the Strings and maps are built. B1's
   BEFORE peak therefore includes about one extra copy of the result's wire bytes, which the shipped read never holds.
   Two consequences follow.
   (a) 1.4 can STOP on a number production never reaches. B1 is about 160 MB of estimated rows, and the extra wire
   copy can push it past 192 MB.
   (b) The AC's proof, "the largest admitted read is at or below 192 MB", is never measured on the code that ships.
   Task 5.1's verify line lists only R and W shapes, not B1, B1-over or a re-check of the 1.10 fit.
   Required:
   - State which path 1.4 measures. Either use a faithful reproduction of the AFTER read in the spec (fetch size,
     `maxResultBuffer`, the D4 loop), or mark 1.4's fit and B1 as provisional.
   - Add to 5.1's verify line: B1 admitted with its AFTER full-path peak at or below 192 MB; B1-over refused; and
     `estimate + driverReserve >= 1.10 x` AFTER full-path peak for every admitted shape.
   - Keep the STOP rule on the AFTER numbers.

2. **Add a boundary shape dominated by per-value overhead, or stop the driver reserve from absorbing the fit (D4,
   D6).** D4's fit takes the smallest coefficients such that `estimate + driverReserve >= 1.10 x peak` over the
   admitted shapes. It is checked at the boundary only by B1, which is char-dominated: one large `text` column.
   - Every other admitted shape (R1-R5) is far below 192 MB, so the constant 32 MiB `driverReserve` makes up a large
     share of the left-hand side for them. A `SqlValueOverheadBytes` / `SqlRowOverheadBytes` that undercounts by tens
     of percent can still satisfy the rule, and the tie-break "then the smallest overheads" actively picks such a
     value.
   - D4 also prices numbers, booleans and nulls with one `SqlValueOverheadBytes`. Yet `queryRows` builds each numeric
     as `JsNumber(BigDecimal(v))` (`SqlConnectorDriver.scala:213-215`), far heavier than the shared `JsNull`. A
     numeric-heavy table is therefore the shape the undercount hurts most.
   - At 25,000 rows, a wide narrow-column table (for example a few hundred numeric/short columns, sized so the estimate
     lands just under budget) is never measured. Its real peak is the per-value undercount multiplied by millions of
     values, with no reserve slack to hide it.
   Required, either or both:
   - Add B2: an overhead-dominated boundary, mostly NUMERIC/DOUBLE plus short text, at 25,000 rows, sized just under
     the budget. Add a B2-over variant. Apply the same decision rule as B1, on the AFTER path per CR 1.
   - Fit the row-estimate coefficients so that the estimate alone (without the reserve) is at least 1.10 x
     (full-path peak minus the measured driver-batch bytes).

### Non-blocking notes

- **Detection must also cover `executeQuery`.** With a fetch size, pgjdbc receives the first batch inside
  `executeQuery()`, before the `rs` try block in `queryRows` (`SqlConnectorDriver.scala:201-204`). In round 1's probe
  (fetch 5, 4 MiB limit, 1 MiB rows), the refusal falls in that first batch. A W3 single-value or W6 refusal in the
  first 100 rows will therefore surface there, not "in the row loop" as D5 says. The 2.1 red specs will catch a miss.
  Still, D5's wording should say "from `executeQuery` or `next()`".
- **`fetchPooled` needs the typed error.** Today `fetchPooled = executePooled(...).map(...)`, and `runGuarded`
  collapses every failure to a `String` through `failureMessage`. To fail with `SourceReadLimitException`, the
  executor needs one of two plumbing changes:
  - an internal `runGuarded` variant that keeps the `Throwable`;
  - a prefix recogniser in `SqlReadLimits`.
  2.1 pins the outcome either way. Naming the choice in D5 would spare the executor a decision.
- D3's `2 x SqlMaxRowBytes` heap stop for 1.3(c) is measured in a probe JVM. Record how the heap was sampled (same
  method as `LargeReadHeapSpec`) so the number is comparable.
- The D2 trade-off says "within a factor of about 6 of the budget". A 100-row table of 400 KiB documents is refused
  although its total, about 40 MB, fits. measurements.md should name that case plainly when it states the shapes
  tested (AC3).

### Gate-defect check (CON-160)

No report I drilled into disclosed unsound evidence mtimes, and no conclusion here rests on mtime ordering. Each claim
above cites file:line or a bytecode offset.
