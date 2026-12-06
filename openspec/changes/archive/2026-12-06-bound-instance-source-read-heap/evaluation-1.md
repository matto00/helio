## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 54192197faff9ff8cc9b756f1620e8de453a8788 against base 9004b57f4b12d9a83744a71c47d49498ebb20d67 (resolved live). Backend only; no
`frontend/**` file changed.

Gates (run by the evaluator, lane DB `helio_hel1987`, `nice -n 19 sbt -J-Xmx3g`, shards):
- New and read-limit suites (`SourceRows*`, `SqlRowReaderSpec`, `*DefaultRead*`, `*LargeReadGate*`, `*RowCap*`, `*SqlRead*`, `*SourceReadLimit*`,
  `ProposalReadLimitStatusSpec`, `SourceReadRefusalSpec`, `*DraftPreview*`): 348 passed, 0 failed.
- `domain.connectors.*` 1017 passed; `domain.engine.* + domain.steps.* + domain.model.*` 2876 passed; `services.pipelines.*` 982 passed;
  `services.sources.* + services.patchsets.* + SourceRowsRefusalSpec` 935 passed; `api.routes.sources.*` 243 passed; `api.routes.pipelines.*`
  1141 passed. Every shard: hel1468-guard failed=0 aborted=0.
- `npm run check:scala-quality`: clean. Every touched source file is under 400 lines (largest: RestApiConnectorDriver.scala 381).
- Not run: the rest of `sbt testFull` (other `api.*` and `services.*` packages). The diff touches `TruncationSink`, which they construct, and it
  compiles, but they were not executed.

### Phase 1: Spec Review — FAIL
Issues:
1. **AC "Realistic concurrent workloads keep working" is not shown, and the ruled pool probably breaks workload (c).** D12.1 chose 352 MB
   because it "keeps realistic workload (c), about 345 MB claimed, working". The 345 MB figure assumed roughly 4.2 KiB per SQL row. D12.2 rules
   7.1 KiB per row. At that rate a 25,000-row R2 SQL root claims the full 192 MB (`sqlClaimBytes`), so (c) claims 2 x 192 + 2 x 39 = 462 MB.
   That is more than the pool, so `groupClaim` caps it at 352 MB: the whole pool.
   Inside that group, `RowsHold.open` gives the first roots to open their full claim. Whichever roots open last (the order depends on the
   ExecutionContext) start with little or nothing, so their first charge needs `tryGrow` on a pool this group already fills. That charge is
   refused at once (busy) unless another root has already settled.
   Example: if the two SQL roots open first they get 192 and 160 MB, and both REST roots get 0. The first REST page is then refused busy unless a
   SQL read finished before it. On an idle instance, (c) therefore passes or fails on timing. D9 named this "completion order" risk in its last
   bullet, but D12.5 accepted only four modes, and this is not one of them. D12.1 says the opposite.
   Workloads (c), (d), (f) and (g) were not measured end to end (measurements.md lines 90-91).
2. **Task 2.6 is not done.** No route spec shows a busy refusal reaching the client before Pekko's 20 s timeout: not the real-bound sample case
   and not the two-join step preview / dry run case. That is the only evidence for the spec scenario "A synchronous route's busy refusal reaches
   the client". The shared-deadline `ClaimBudget` is unit-pinned, but nothing proves a request-bound route actually gets it. Two mutations from
   4.2 depend on this spec: "per-claim waits for a request-bound unit with joins" and the 503 + Retry-After answer on the sample, dry run, step
   preview, SQL refresh/preview/infer and a run's errorLog. `SourceRowsRefusalSpec` covers only the string classification.
3. **D12.3 asked for a measured text and PDF mapping, and it was not measured** (measurements.md line 72-75: "not separately measured", "not
   measured against a real PDF").
4. Not blocking on its own: task 2.8 (red first) was met only for 2.1, 2.2 and 2.7. For 2.3-2.5 the executor relied on mutations M4-M8, which
   it recorded honestly. Several 4.2 mutations were never run (claim per root, release REST rows before charging, fairness off for the rows
   pool, grow made to wait, per-claim waits for joins). The deviation list in `cycle1-done.md` is accurate; I checked each item against the
   diff and the evidence files.

Honored: C1 (the only waiting acquisition is `RowsHold.claim` while the unit holds nothing; `RowsAccount.charge` uses `tryGrow` and never
waits; the rows claim comes before REST slot/body/parse in `fetchInUnit`; SQL claims before the connection in `runGuarded`). C2 values match
`SourceReadLimits`: 352 MB, 7271 B per SQL row, 8192 B per REST row, `restRowBytes` 8/152/36/2, `csvClaimBytes` 8/76/2.45, waits 10 s per
request and 30 s background (scheduler, auto-run, backfill), fairness 1,000 ms. The busy message is in both `isLimitError` and `isBusyError`.
The CLAUDE.md paragraph is updated. Neither reserved file was touched.

### Phase 2: Code Review — FAIL
Issues:
1. **Regression: the draft preview's refusing `loadSource` is now overwritten on every node.** `EngineTreeWalkOps.scala:205` sets
   `nctx.copy(loadSource = secondaryLoader(dataSourceRepo, ...)(hold))` after `contextTransform` has run. For the draft preview, that
   transform is `DraftPreviewStandIns.draftContext`, which sets `loadSource` to fail ("Draft preview never reads a data source", HEL-1630
   D2/D3). The new loader uses the real `dataSourceRepo` that `DraftPreviewService.scala:191` passes to `executeTree`.
   This is not reachable today: `secondaryRows` checks `resolveSecondarySource` first, and the context's `dataSourceRepo` is the refusing
   repository. But the stand-in that makes a stray read "fail loudly" is now dead, and any future direct `ctx.loadSource` call in a draft
   preview would read a real source. No spec pins it, which is why every gate passed.
2. **Dead code in a test**: `SourceRowsRunSpec.scala` `claimOf` (line ~62) is never used, and `private def unused()` (last line) exists only
   to silence the unused warnings for it and for the `Success` import.
3. **Repeated coefficients**: `EnginePreReadOps.scala:667` hard-codes `8L + 6L * 76L + 2L * ...`, a copy of the ruled CSV coefficients in
   `SourceReadLimits.csvClaimBytes`. If the owner retunes them, the PDF estimate silently diverges.
4. Not blocking: `InProcessExecutionBackend` now loads the file/dataset roots before it starts any SQL/REST root (D4 asks for this), so a mixed
   run's remote roots wait for the file parses. This adds latency and is not stated in measurements.md.

Otherwise: the pool and hold logic is sound. Close is idempotent, a grant that races close is released, after close `shrink`/`giveBack` do
nothing, and fairness applies in both `acquire` and `release`, while `tryGrow` bypasses it. The SQL busy exception aborts the connection and is
treated as poisoning it. Each module has a single responsibility and the types are explicit. No inline FQNs.

### Phase 3: UI Review — N/A
No UI-affecting file changed (no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change).

### Overall: FAIL

### Change Requests
1. **Measure workload (c) end to end** with the shipped code on the real 352 MB pool: one run with 2 x R2 25,000-row SQL roots and 2 x paged
   5,000-row Sleeper REST roots, through `InProcessExecutionBackend.execute`. Measure it with a fast REST upstream and with a REST upstream
   slower than the SQL reads, at least 5 repetitions each, on an otherwise idle pool. Also measure (d), (f) and (g) per design D6, and record
   shape, concurrency, outcome and waits in measurements.md.
   If (c) is ever refused busy on an idle pool, that is a new failure mode outside the four D12.5 accepted, and it contradicts D12.1. Either fix
   it in code, without breaking C1 (for example, a root's allotment taken from what it actually charges rather than handed out in open order,
   so a capped group does not starve its last-opened roots), or the orchestrator must put it to the owner with the numbers before shipping.
   Also correct D12.1's "about 345 MB claimed" to the claim the ruled coefficients actually produce (462 MB uncapped).
2. **Write the task 2.6 route specs.** Make a standalone unit's pool injectable so a spec can hold it full without touching
   `SourceRowsPool.shared`. Today `RowsUnit.run` (SourceRowsPool.scala, `if (own) new RowsHold(SourceRowsPool.shared, ...)`) and
   `SqlConnectorDriver.runGuarded` hard-code the shared pool. They should take the pool from the engine's `rowsPool` seam, or from a parameter
   that defaults to the shared pool.
   Then pin:
   - 503 + `Retry-After: BusyRetryAfterSeconds` + the curated message on the sample (REST or SQL, and CSV or dataset), a dry run, a step
     preview, a SQL refresh/preview/infer, and a real run's errorLog;
   - the real-bound case: the sample against a held-full pool through the bound HTTP server answers before 20 s;
   - the two-join case: the root claim is admitted, the secondary claims do not fit, and the answer comes before 20 s.
   Run and record the "per-claim waits for a request-bound unit with joins" mutation against it.
3. **Restore the draft preview's source refusal.** At `EngineTreeWalkOps.scala:205`, do not overwrite a `loadSource` that a `contextTransform`
   has set. For example, bind the per-node hold only when `ctx.resolveSecondarySource.isEmpty`, or build the per-node loader before the
   transform and apply the transform per node. Add a spec: a draft-preview context's `loadSource` still fails with "Draft preview never reads a
   data source" when invoked during a walk.
4. **Delete `claimOf` and `unused()`** from `SourceRowsRunSpec.scala`, along with the `Success` import that only `unused()` keeps alive.
5. **Replace the PDF literal** at `EnginePreReadOps.scala:667` with `SourceReadLimits.csvClaimBytes(1L, 6L, 0L) + 2L * chars`, or a named
   `SourceReadLimits` helper, so the PDF true-up uses the ruled coefficients.
6. **Measure text and PDF kept heap** as D12.3 requires: a large text file, and a generated multi-page PDF built with the PDF library the
   extractor already uses. Record the estimate-to-peak ratio for each in measurements.md.
7. **Run and record the 4.2 mutations still open**: claim per root instead of per run (expected red: `SourceRowsRunSpec` "take ONE group
   claim"); release REST rows before charging; fairness off for the rows pool (add a one-line assertion that `SourceRowsPool.shared` is built
   with `SourceRowsFairnessMillis`, so the mutation has something to fail); grow made to wait.

### Non-blocking Suggestions
- `SqlRowReader.aborts` is an unbounded `newCachedThreadPool`. Concurrent SQL reads now bound it in practice, but a fixed small pool or a
  documented bound would match D10's "small daemon executor".
- State in measurements.md that a mixed run loads its file/dataset roots before its remote roots (latency), and that the saved step preview's
  group claims the full row cap.
- Before the PR, run the remaining `api.*` and `services.*` packages, which this evaluation did not run.
