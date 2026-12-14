## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 807db0274ab337473a20aa95263d522463400944. The planning artifacts are uncommitted in the change dir. I read the live code and did not rely on the artifacts' own descriptions of it.

### Round-1 change requests: did each one land in the plan?

1. **CR1, run-root group claim: addressed.** The proposal ("What Changes" item 2, Impact), design Context, D1 site 2, D2 "Run", Goals and the spec delta (new scenario "Pipeline run with a refused SQL root...") all now cover `InProcessExecutionBackend.loadRoots`. Checked against the code:
   - `InProcessExecutionBackend.scala` 56-61 creates the hold, then `preRead`, then `hold.claim(engine.groupClaim(claims))`. Site 2 is placed before the `preRead` sequence, so it runs before any claim.
   - `RowsHold.close()` on a hold that was never claimed is harmless (`SourceRowsPool.scala` 185-189: held 0, pending null). The existing `.transform { if failure hold.close() }` (line 77) is enough.
   - Pre-check failure shape against today's empty-pool shape. Today, on an empty pool, a refused SQL root goes `EngineSourceLoadOps` 123 `withRowCap` -> `fetchPooled` -> `executePooledRaw` -> `runGuarded` -> the in-Future guard -> `Left(SqlQueryRefusedException)`. Then `fetchPooled` 320 hits the generic `Left(e)` branch, gives `Left(SqlFailureMessage(e))` = the guard's message verbatim (`SqlFailureMessage.scala`), and `EngineSourceLoadOps` 124 turns that into `Future.failed(new IllegalArgumentException(msg))`. Site 2 produces `IllegalArgumentException(SqlFailureMessage(e))`: the same type and message.
   - Every run caller gets this value through the same `backend.execute` future:
     - `PipelineRunExecutor` 274 (real and dry runs; `transformWith Failure` -> `executeRunFailure`)
     - `PipelineRunPreview` 198 (source arm, one root) and 279 (step/Output)
     - `PipelineRunBackfill` 131 and 148
     None of them branches on timing, so each mapping (errorLog, dry-run status, preview status) is unchanged by construction.
   - The only other `PipelineExecutionBackend` is `SparkJobSubmitter`, which takes no rows claim.
   - No other group claim exists in main: the only `groupClaim` call is `InProcessExecutionBackend` 60.
   - The input is the same. `loadRoots` holds the same `ds: SqlSource` that reaches `fetchPooled`. `withRowCap` only derives the cap, and `SqlSourceConfig` has no query templating. So `check(s.config.query, s.config.dialect)` sees exactly what `runGuarded` sees.
2. **CR2, real run-path tests: addressed.** D3 (g)-(i) use an engine with `rowsPoolOverride`. That is a real constructor parameter (`InProcessPipelineEngine.scala` 121), already used with `new InProcessExecutionBackend(engine, noStepRepo)` in `SourceRowsJoinDeadlineSpec` 59-69. (c) is relabelled as the sample/secondary path. M4 (delete site 2, keep site 1) is named and would turn (g) red: the group claim waits on the full pool and fails busy.
3. **CR3, M3 / null query: addressed.** D1 returns `Some(e)` on `Failure`, and (f) asserts `"SQL execution failed"` with a full pool. M3 drops the `Try`. For a throw at site 2, D1 gives `IllegalArgumentException(SqlFailureMessage(NPE))` = "SQL execution failed". That matches today: the NPE inside the `runGuarded` `Try` becomes `Left`, then the generic branch, then the same IAE. `SqlSourceConfig.query` is a plain `String` field, so a null is constructible in a test.
4. **CR4, regression shards: addressed.** Task 3.1 now lists `SourceRowsDeadlockSpec`, the run/group-claim specs and a grep rule for `groupClaim|newRunHold|busy = true|rowsPoolOverride`.

### Fresh review of the revised plan

- **Helper design (D1) is sound.**
  - There is one `Try(ReadOnlySqlGuard.check(...))` with two callers. The in-Future check is removed, so M1 and M2 are observable.
  - Site 1 returns `Future.successful(Left(e))` before `claimSource.newUnit()`, so no unit is created and there is nothing to close or settle.
  - The engine package cannot see `SqlFailureMessage` (`private[connectors]`). D1 therefore exposes a message form on `SqlConnectorDriver` rather than widening `SqlFailureMessage`. That is correct.
  - Other `ReadOnlySqlGuard.check` callers are request-config validation (`SourceConfigValidation`, `SourceInferTestOps`, `ProposalStructureOps`, `PipelineProposalAnalyze`) and the `SELECT 1` connection probe (`SqlConnectionProbe`). None of them is the stored-query read path, so the "one place" rule holds.
- **Test feasibility, case by case:**
  - (a) and (e): `execute` takes `claim: SqlRowsClaim`. On a full pool today, `claimAndOpen` -> `None` -> `SqlRowsBusyException` -> the busy message. That is red, and it is green after the fix.
  - (b): `executePooled` with `claim` and a postgresql source takes the pooled `runGuarded` branch (line 290). Today the guard runs before `withConnection`, so no database is needed on either pool state.
  - (c): `fetchPooled(rowsHold = unclaimed)` -> `claimAndOpen` -> `claim` waits -> `None` -> line 319 fails the Future with `busy = true`. That is red; after the fix it returns `Left(msg)`.
  - (d): the control behaves the same before and after.
  - (f): covered under CR3 above.
  - (g) and (h): a single-root run with steps empty takes no `stepRepo` round-trip (line 49). The refused query never connects, so no database is needed. `pool.waiting`/`inUse` are observable.
  - (i): the control behaves the same before and after.
  - Route case: `refreshSql`/`previewSql` call `inferSchemaPooled`/`executePooled` with `claim = sqlRowsClaim` and run no service-level guard first. A stored `DELETE FROM t` therefore reaches the driver, and the case really is red today.
- **Existing tests that stub root loading** (`RunBackendFixture`, `SourceRowsGroupAllotmentSpec`) use `DatasetSource` roots, so site 2 cannot break them. The run-path tests with SQL roots (`InProcessPipelineEngineConnectorsSpec`) use guard-accepted queries.
- `SqlConnectorDriver.scala` is 389 lines. D4's fallback (a small `SqlQueryGuardGate.scala`) handles the ~400 cap. `InProcessExecutionBackend.scala` is 93 lines.

### Verdict: CONFIRM

### Non-blocking notes

- **A second behaviour change beyond the stated ordering consequence.** In a multi-root run with a refused SQL root, today's empty-pool path still pre-reads the file/dataset roots and starts the other remote roots. Those are real HTTP reads, and a REST root records HEL-1901 paging observations through `applyPagingObservations`. After site 2, none of that happens. This is the better behaviour, and it matches what today's full-pool path already does (the claim fails before any root starts). Consider adding one sentence beside D1's "Ordering consequence" so nobody later reads it as a regression.
- **Spec scenario wording.** "The same failure it gives with an empty pool" holds when the refused root is the run's only fault. D1 already states the multi-fault case, so this needs no change.
- **Task 3.1: consider listing these specs explicitly.** The grep may not catch them:
  - `InProcessPipelineEngineConnectorsSpec` (SQL roots through the engine)
  - `SourceRowsSqlSpec`
  - `SourceRowsWorkloadSpec`
  - `PipelineRunRoutesSpec`
- **(g): assert the exception class too.** Assert `IllegalArgumentException` explicitly as well as `!isInstanceOf[SourceReadLimitException]`. The HEL-1964 run mapping (`PipelineRunTerminalWrites` 106-107) branches on that class.
