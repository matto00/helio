## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ba471eaea1b14c01ad018365383f05124e6ab920` against the live-resolved base `b4a3078c8666154c50134919db716203d273638a` (`resolve-review-base.sh`, exit 0). The branch is current with origin/main. Commits: 4078da4e8 (red run) and ba471eaea (implementation). The change is backend only, so there was no UI step.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=task/sql-direct-callers-rows-claim/HEL-2000`.

**AC1: inventory.** I grepped `SqlConnectorDriver` across `backend/src/main/scala` myself. The only read entry points outside the driver are:
- `SourceRefreshPreviewOps:39` (`inferSchemaPooled`) and `:81` (`executePooled`)
- `SourceInferTestOps:17` (`inferSchema`) and `:60` (`ConnectionTest.run`, row 8)
- `PipelineProposalAnalyze:284`
- `CreateSourceEnvelope:61` (`buildSql`, reached from `SourceService:108` and `SourceConfigEditService:116`)
- `SourceService:253` (dry run)
- `EngineSourceLoadOps:123` (`fetchPooled` with a loader-unit hold)

Every other hit is `validateConfigShape`, `checkConfigEgress`, `connect` (`SqlPoolRegistry`), `metadata` or a comment. `PipelineProposalAnalyze:321` is the REST `c.inferSchema`. `DataSourceService` never reads SQL; it only renames at line 213. This matches design D1, and `SqlDirectCallerInventoryGuardSpec` pins it per (file, entry) count.

**AC2: each direct read takes a claim.** `runGuarded` (`SqlConnectorDriver.scala:212-235`) builds the own unit from `claimSource.newUnit()`. That unit claims `sqlClaimBytes` through `claimAndOpen` before `withConn` and closes on both exits. `SourceService.sqlRowsClaim` is threaded to rows 1-7 (diff read in full). The residuals (row 8, D3, D5, and the D4 shapes) are stated with reasons in design.md, the spec delta and CLAUDE.md.

**AC3: 503 + `Retry-After` + the curated message, red without the claim.**
- The specs assert `Left(ServiceUnavailable(SourceRowsBusyMessage, BusyRetryAfterSeconds))` at the service layer for rows 1-4.
- I confirmed that each of those routes (`SourcePreviewRoutes:59,103,108` and `PipelineRoutes:51`) completes through `ServiceResponse.run`. That function maps `ServiceUnavailable` to 503 with a `Retry-After` header (`ServiceResponse.scala:83-86`).
- `SqlDirectClaimBoundSpec` drives refresh through a real bound HTTP server: 503, `Retry-After`, the body includes the message, and the answer arrives after at least 9 s and under 20 s with 0 resolves.

**Production defaults are behaviour-identical to main.**
- `SqlRowsClaim.default = SqlRowsClaim(SourceRowsPool.shared, () => ClaimBudget.request())`. The budget is a factory, called in `newUnit()` inside `runGuarded`, which is the same evaluation point as main's `new RowsHold(SourceRowsPool.shared, ClaimBudget.request())`. The 10 s deadline therefore still starts when the read starts.
- The pool is the same `lazy val shared` instance. The only difference is that it may now be forced when the `SqlRowsClaim` object first initialises; it is a plain constructor, so this is benign.
- The production wiring (`ApiRoutesPipelineWiring.scala:119`) constructs `SourceService` without the seam, so it gets the default.
- `fetchPooled` passes `SqlRowsClaim.default`, which is unused there because the engine passes a non-null hold.
- `buildSql` passes `Map.empty` overrides. The old SQL call sites passed no overrides, so they also got the default `Map.empty`.
- `SqlFailureMessage` is a verbatim move of `failureMessage`. Its logger is still `SqlConnectorDriver$`, as seen in the SourceRowsSqlSpec log line `c.h.d.connectors.SqlConnectorDriver$`.

**New specs green (my run).** `testOnly SqlDirectClaimRoutesSpec SqlDirectClaimResidualsSpec SqlDirectClaimBoundSpec SqlDirectCallerInventoryGuardSpec`: `Tests: succeeded 19, failed 0`, `All tests passed.`

**Mutation M1, re-applied by me: no claim in the own-unit branch.** I changed `unit.claimAndOpen(claim)` to `(if (own) Future.successful(Some(unit.open(0L))) else unit.claimAndOpen(claim))`, which skips the claim entirely rather than using the executor's zero-byte claim. Results, read from the JUnit XML rewritten at 12:09:
- Routes: 8 tests, 7 failures (`2!=0, 2!=0, 1!=0, 1!=0, 2!=1, 2!=1, 2!=1`). The row-8 guard stays green.
- Residuals: 6 tests, 6 failures (`2!=1, 2!=1, 4!=2, 2!=1, 2!=1, 2!=1`).
- Bound: 1 failure (`102.279207 was not greater than or equal to 9000.0`).

The reds are real, and the resolve count is the discriminator, as C1 requires.

**Mutation M2, re-applied by me: the injected pool is ignored.** I changed `claimSource.newUnit()` to `new RowsHold(SourceRowsPool.shared, ClaimBudget.request())`. Results, from the XML rewritten at 12:09:48-52:
- Routes: 7 of 8 failures (same counts as M1).
- Residuals: 6 of 6 failures.
- Bound: 1 failure (`200 OK was not equal to 503 Service Unavailable`).

I reverted both mutations with `git checkout --`. `git status --short` afterwards shows only the evaluator's untracked `evaluation-1.md`.

**Regression suites (my runs, all green):**
- `SourceRowsPoolSpec`, `SourceRowsDeadlockSpec`, `SourceRowsRunSpec`, `SourceRowsSampleBusySpec`, `SourceRowsRefusalSpec`, `SourceRowsSqlSpec`: 42/42 succeeded, hel1468-guard `failed=0`.
- The HEL-1864 SQL suites, from the JUnit XML, all with 0 failures and 0 errors:
  - `SqlTlsSpec` 14, `SqlTlsPostgresSpec` 9, `SqlTlsMysqlSpec` 8, `SqlTlsPoolSpec` 1
  - `SqlTlsRoutesSpec` 5, `SqlTlsAnalyzeProposalRoutesSpec` 1, `SqlTlsRunStatusSpec` 6, `SqlTlsModeEditSpec` 2
  - `SqlConnector*` (Spec 13, Guard 41, EgressGuard 15, ConfigShape 27, Rebinding 7, Tls 5)
  - `SourceReadLimitSourceStatusSpec` 13, `SqlSourcePoolingServiceSpec` 4, `ProposalReadLimitStatusSpec` 7, `SourceCreatePostInsertCleanupSpec` 5
- The whole `com.helio.services.sources.*` package plus the analyze-proposal, config-edit, `CreateSourceEnvelope` and inline-SQL suites: 55 suites, 541 succeeded, 0 failed. Three were cancelled; all three are `HELIO_MEASURE=1` report-only measurements.
- For the full suite I relied on the evaluator's `testFull` claim of 10 shards and 12,350 succeeded. The shard numbers in its scratch evidence add up to that total. I re-ran every package this diff touches myself.

**File sizes.** The largest touched file is `SqlConnectorDriver.scala` at 373 lines. Every touched file is under 400.

**Spec delta and CLAUDE.md statements checked against the code:**
- `resolveInlineRootSourceId` keeps only `csr.source.id` (`PipelineRootWrites:68`), so pipeline create, `addRoot` and patch-set apply drop the message.
- `PatchSetPipelineResolvers:164-168` passes `fetchError` only to `checkOutputs`, which gives the silent success or the field-mapping refusal.
- Config edit re-reads only on data-shaping keys, and the spec changes `query`.
- Proposal apply returns a blocked run with the message (pinned).

Each residual is pinned by `SqlDirectClaimResidualsSpec`, which ran green.

### Verdict: CONFIRM

### Non-blocking notes
- The rows 1-4 specs pin the service result, not each HTTP route. Design D6 asked for "real routes". Every route goes through the shared `ServiceResponse.run` mapping, and the bound spec proves the mapping over HTTP for refresh, so the wire outcome is established. A future change to any of those routes' completion would not be caught here.
- The mapped patch-set-preview residual case asserts only that the message is included, not the error type or status. Proposal validate asserts `BadRequest`.
- The inventory guard is a text scan: an alias (`val d = SqlConnectorDriver; d.inferSchema(...)`) or a wildcard import would evade it. It is labelled as a guard; the proof is in the route specs.
- Process disclosure: on my M2 run and my HEL-1864 shard I mistakenly used `> /dev/null` and `| tail -0` on the sbt command, against the binding no-redirect rule. Both results above come from the freshly rewritten JUnit XML (timestamps checked against the run time), not from console output. My other runs were unredirected.
- Gate-defect check (CON-160): the evaluator's report does not disclose unsound mtimes. My own reliance on XML mtimes is only to select the files of the run I had just made, and each file's content (the failure messages) self-authenticates the mutation.
