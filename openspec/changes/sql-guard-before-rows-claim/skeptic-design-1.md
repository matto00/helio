## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 807db0274ab337473a20aa95263d522463400944 (planning artifacts are uncommitted in the change dir).

### What I verified (with evidence)

- **Every driver-level SQL read goes through `runGuarded`: confirmed.** `SqlConnectorDriver.scala`: `execute` -> `executeRaw` -> `runGuarded` (204, 216);
  `executePooled` -> `executePooledRaw` -> `runGuarded`, or `executeRaw` for non-postgres (277, 289-290); `inferSchemaPooled` -> `executePooled` (300);
  `fetchPooled` -> `executePooledRaw` (312); both `inferSchema(config, ...)` overloads -> `execute` (357, 367); `fetch` -> `execute` (383).
  A grep of `backend/src/main/scala` for `SqlConnectorDriver.(execute|fetch|inferSchema|executePooled|connect)`, `SqlRowReader.read`,
  `SqlPooledAccess.withConnection` and `DriverManager.getConnection` finds no other row-reading caller (the `PipelineRunNotifyBus` hit is Helio's own DB;
  `testConnection` is the `SELECT 1` probe, no claim). Service callers: `SourceRefreshPreviewOps` 39/81, `SourceService` 253, `SourceInferTestOps` 17,
  `CreateSourceEnvelope` 61, `PipelineProposalAnalyze` 284, `EngineSourceLoadOps` 123.
- **D2 (refusal shape unchanged): confirmed at the driver level.** Today the guard throws `SqlQueryRefusedException(msg)` inside
  `Try{...}.toEither` (245-248), giving `Left(SqlQueryRefusedException(msg))`; `SqlFailureMessage.apply` maps it to `msg` verbatim; `fetchPooled`'s
  `case Left(e) => Future.successful(Left(failureMessage(e)))` (320) handles it (it is not `SqlReadLimitException`, `SqlTlsRefusedException` or
  `SqlRowsBusyException`). Returning `Future.successful(Left(SqlQueryRefusedException(msg)))` early is the same value. One difference worth stating:
  today the `.transform` (250) also runs `acct.settle()`; on the early path there is no account, so nothing to settle. Correct, not a defect.
- **D1 `Try`: justified, and a throwing input does exist.** `ReadOnlySqlGuard.check` (51) -> `run` -> `wireText(query)` calls `query.getBytes(...)`:
  a `null` query throws NPE. The lexer itself guards indices (`at(j)` bounds-checks, loops test `j < n`), so I found no throw for non-null text.
  `StackOverflowError` is fatal and is not caught by `Try` today either. So M3 is testable with a `null`-query config if one can be built
  (`SqlSourceConfig` is a case class; nothing stops `query = null` in a test). The design says "do not invent one"; a null query is real and cheap.
- **D3 seams exist.** `WeightedReadPool(capacity, fairnessMillis, clock)` with observable `inUse` and `waiting` (`DefaultReadPools.scala` 24, 107,
  110); `RowsHold(pool, budget, group)` with `heldBytes`, `claim`, `claimAndOpen`, `close` (`SourceRowsPool.scala`); `ClaimBudget.requestDeadline(wait)`
  / `perClaim(wait)`; `SqlRowsClaim(pool, () => ClaimBudget)` (`SqlRowsClaim.scala`). `SqlDirectClaimFixture` (141 lines) already has `FullPool`
  (a 64 KiB pool held full by a filler, `claim(wait)`, `release()`), `Stack(claim)` with a seamed `SourceService`, embedded Postgres, and
  `seedSql(user, query)`, which inserts a raw `data_sources` row with any query, bypassing create validation. `SqlDirectClaimRoutesSpec` (110 lines)
  already asserts `refresh`/`preview` under `withFullPool` -> `busy503`.
- **Route-level case: feasible as written.** `seedSql(user, "DELETE FROM t")` + `refresh`/`preview` through `Stack(fullPool.claim(...))` vs an empty
  pool; `refreshSql`/`previewSql` map a `Left(err)` through `SourceReadRefusal.connectorFailure(err)`, so both sides of the parity assertion are
  directly comparable `ServiceError` values, as the existing busy assertions already are.
- **NOT covered: engine runs, dry runs, step/Output previews and Output backfill take a group rows claim BEFORE `runGuarded` is reached.**
  `InProcessExecutionBackend.scala` 53-61: `val hold = engine.newRunHold(truncationSink.claimBudget, group = true)`, then
  `hold.claim(engine.groupClaim(claims))`, and `case false => Future.failed(new SourceReadLimitException(SourceRowsBusyMessage, busy = true))`, all
  before any root's `loadRowsWithStats` -> `fetchPooled` -> `runGuarded`. Callers of that `execute`: `PipelineRunExecutor.scala` 274 (real and dry runs),
  `PipelineRunPreview.scala` 198 and 279 (step/Output preview), `PipelineRunBackfill.scala` 131 and 148. Inside an already-claimed group,
  `claimAndOpen` -> `openWhenReady` never touches the pool, so moving the guard inside `runGuarded` changes nothing for these paths: a stored SQL root
  the guard refuses, under a full rows pool, still waits the group claim budget (10 s request-bound, 30 s background) and still fails with the busy
  message (503 + Retry-After). This is the ticket's headline path ("engine run" is the first item the driver notes ask to verify) and AC1 says "whatever
  the pool state". The proposal states the opposite ("the one move covers engine runs, dry runs, ..."), and design D3(c) would not catch it: it hands
  `fetchPooled` an UNCLAIMED `RowsHold`, which is how the sample path (`loadRowsWithStats` with `rowsHold == null`, `EngineSourceLoadOps` 35-37) and
  secondaries (`secondaryLoader`, `InProcessPipelineEngine` 249-251) work, but not how a run root works. A green (c) would therefore certify a path
  the fix does not cover for roots.
- Paths the planned move does cover (claim taken inside `runGuarded`, or on an unclaimed hold): refresh, preview, SQL infer, create/config-edit
  fetch, analyze-proposal, the sample route, and join/union/lookup secondaries.
- `SqlConnectorDriver.scala` is 389 lines; D1 removes one line and adds a few, so the C7 cap is plausible.

### Verdict: REFUTE

### Change Requests

1. **Cover the run-root group claim (AC1).** In `InProcessExecutionBackend.execute`'s `loadRoots` (lines 56-61), run
   `ReadOnlySqlGuard.check(s.config.query, s.config.dialect)` on every `SqlSource` root BEFORE `hold.claim(engine.groupClaim(claims))`, and fail
   with exactly what such a root produces today on an empty pool. Today: `fetchPooled` returns `Left(msg)` and `EngineSourceLoadOps` 124 turns it into
   `Future.failed(new IllegalArgumentException(msg))`. Pin that exact shape, not an assumed one. Put the check in one shared helper (for example
   a `SqlConnectorDriver` method that returns `Option[String]`, the guard's refusal) so the driver and the backend cannot diverge. Update
   proposal.md "What Changes" and "Impact", design.md Context, D1, D2 and Goals, and the spec delta. Today the artifacts say one move in `runGuarded`
   covers runs; it does not.
2. **Replace D3(c) with tests that exercise the real run path.** Add a case through `InProcessExecutionBackend.execute` (or `PipelineRunPreview` or
   `PipelineRunExecutor`, whichever has an injectable engine `rowsPool`; the design must name it after checking `EnginePreReadOps.rowsPool`'s seam)
   with a full rows pool and a stored guard-refused SQL root. It must return the guard message promptly and never `busy = true`, and be red on current
   code. Also add an empty-pool parity case that shows the same run error/`errorLog` either way. Keep the unclaimed-hold `fetchPooled` case only if
   it is relabelled as the sample/secondary path. Add a mutation that removes the backend pre-check and keeps the `runGuarded` move: the run case must
   go red.
3. **M3 is applicable: do not leave it "not applicable".** `ReadOnlySqlGuard.check` throws NPE on a `null` query (`wireText` -> `getBytes`). Specify
   that the early check returns `Left(e)`, giving "SQL execution failed" as today, with no claim, and that M3 (drop the `Try`) turns it into a failed
   Future and the test goes red. If the executor finds `SqlSourceConfig` cannot carry a `null` query in a test, they record that instead. If CR1's
   backend pre-check also calls the guard, say how a throw there is handled.
4. **tasks.md task 3.1: add the engine-run regression shards** affected by CR1: `SourceRowsDeadlockSpec` is listed. Also add the specs that pin
   group-claim behaviour and run busy refusals (grep `backend/src/test` for `groupClaim`, `newRunHold` and `busy = true`).

### Non-blocking notes

- D3(a) timing: there is a non-timing observable too. With the guard first, the returned Future is already complete when `execute` returns, and
  `pool.waiting == 0` / `pool.inUse == filler` straight after the call. Prefer those to `elapsed < budget/2`, or use both.
- The guard moves from the `ec` thread (inside `Future { blocking ... }`) to the caller's thread. It is a pure CPU lexer, and service entry points
  already run it synchronously, so this is acceptable. A one-line mention in design.md would help.
- The route case fits in `SqlDirectClaimRoutesSpec` (110 lines) without passing the ~400-line cap.
