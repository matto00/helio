## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ba471eaea1b14c01ad018365383f05124e6ab920` against the live-resolved base `b4a3078c8` (origin/main). The commits are 4078da4e8 (red run) and ba471eaea (implementation). Backend only. There is no frontend, schema or `openspec/specs/**` diff.

Raw evidence: `/home/matt/Development/helio/.concertino/scratch/HEL-2000/eval/evaluator-cycle1-evidence.txt`. Its numbers are copied below.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- **AC1 (inventory).** Design D1 lists rows 1-9. I checked every `SqlConnectorDriver` reference in `backend/src/main/scala`. The only read entry points outside the driver are the seven D1 call sites, `ConnectionTest.run` (row 8) and `EngineSourceLoadOps.fetchPooled`, which is the engine's own loader unit. `ConnectorRegistry` uses only `metadata`. `SqlPoolRegistry` and `SourceConfigValidation` use `connect`, `validateConfigShape` and `checkConfigEgress`, which are not reads. The inventory is complete.
- **AC2 (each takes a claim).** Rows 1-7 now pass `SourceService.sqlRowsClaim` through every path:
  - refresh and preview: `SourceRefreshPreviewOps.scala:39,81`
  - infer: `SourceInferTestOps.scala:17`
  - analyze: `PipelineProposalAnalyze.scala:280-284`, falling back to the default when `sourceService` is null
  - create: `SourceService.scala:108`
  - config edit: `SourceConfigEditService.scala:116`
  - inline dry run: `SourceService.scala:253`

  Row 8 (connection test) and D3/D5 (separate budgets per read) are stated as residuals with reasons in the design, the spec delta and CLAUDE.md.
- **AC3 (503 + Retry-After, red without the claim).** Met for rows 1-4. Rows 5-7 keep the HEL-1964 shapes, which design D4 states openly. The spec delta and CLAUDE.md say the same and give the reason. This is not a silent reinterpretation, and the design gate CONFIRMed it (round 4). It is still a deliberate narrowing of the ticket's AC3 wording, so it belongs in the PR body (see Suggestions).
- **Tasks.** All tasks are marked done and match the diff.
- **Scope.** `SqlFailureMessage.scala` is a pure move of `failureMessage`. It is the same match, and the logger name is still `SqlConnectorDriver$`: E3's run logged `c.h.d.connectors.SqlConnectorDriver$`. The move kept `SqlConnectorDriver.scala` small: 391 lines before, 373 now. Nothing else is outside scope.
- **No regressions.** `testFull` is green across all 10 shards (Phase 2).
- **Contracts.** No API or schema change. None is needed.
- **Planning artifacts** match the implemented behaviour.
- **C1.** Every route and residual spec asserts that `sqlResolveHost` was called exactly the stated validation-time number of times:
  - 0 for refresh, preview, infer and analyze
  - 1 for create, config edit, dry run, validate, patch-set preview and pipeline create
  - 2 for proposal apply

  The bound spec asserts 0. Honoured.

### Phase 2: Code Review — PASS
Issues: none blocking.

**Gates, run by me:**
- `testFull` in 10 shards (`HELIO_TEST_SHARD_COUNT=10`), all on the lane DB: 0 failed and 0 aborted in every shard, with hel1468-guard reporting `failed=0` each time. 12,350 tests succeeded. 16 were cancelled; all of those are gated measurement specs unrelated to this change.
- The three known non-flakes ran and passed: `SourceRowsDeadlockSpec`, `ApiRoutesCorsExposeRunGuardSpec` and (by suite listing) the pool and HEL-1964 suites `SourceRowsSqlSpec`, `SourceRowsRunSpec` and `SourceReadLimitSourceStatusSpec`.
- Gate coverage is now complete. This replaces the executor's partial package runs and its reliance on JUnit XML alone.
- Root hook checks all exit 0: `check:repo-integrity`, `format:check`, `check:spec-structure`, `check:openspec`, `check:scala-quality`, `check:test-temp-dir-hygiene`, `check:no-credential-leak`, `check:schemas`.
- Frontend gates are not triggered.

**Production unchanged.** `SqlRowsClaim.default` is `SqlRowsClaim(SourceRowsPool.shared, () => ClaimBudget.request())`. The budget is a factory, called in `newUnit()` from `runGuarded` (`SqlConnectorDriver.scala:218`), which is the same point where `new RowsHold(SourceRowsPool.shared, ClaimBudget.request())` was evaluated before. So the 10 s deadline still starts when the read starts, not when the service is constructed. `ApiRoutes` and the wiring construct `SourceService` without the seam, so they get the default. `fetchPooled` (the engine path, `rowsHold` non-null) passes `SqlRowsClaim.default`, which is never used there. `CreateSourceEnvelope.buildSql` passes `Map.empty` overrides, which is the same as the old default argument on both SQL call sites.

**Red baseline is real and committed first.** I checked out 4078da4e8 in a detached scratch worktree and ran the specs:
- Routes spec: 7 of 8 red (`2!=0, 2!=0, 1!=0, 1!=0, 2!=1, 2!=1, 2!=1`). The row 8 guard is green by design.
- Bound spec: red (`200 OK was not equal to 503`).

This matches `evidence/red-baseline.txt`.

**Mutations, re-run by me at HEAD:**
- **M1, no claim in the own-unit branch** (`claim = 0L` when `own`).
  - Routes spec: 7 of 8 red, with the same counts as above.
  - Residuals spec: 6 of 6 red (`2!=1, 2!=1, 4!=2, 2!=1, 2!=1, 2!=1`).
  - Bound spec: red (`105.8 ms was not >= 9000`).
  - This confirms the executor's note: without the claim the status is still 503, from the first row charge. That makes the resolve-count and elapsed-time assertions the real discriminator, as C1 requires.
- **E3, my own mutation: the injected budget is ignored** (`newUnit` uses `ClaimBudget.request()`). Routes spec: 7 of 8 red, each about 10,000 ms against the < 5000 ms bound. The budget seam is therefore discriminated too.

The scratch worktree has been removed. `git worktree list` shows no straggler.

**The inventory guard is not vacuous.** It strips comments and compares the per-(file, entry) count map to the real `main` tree with `shouldBe`, not a subset check. It goes red for an extra call in a file already listed and for a new file; both cases are in the spec and green. Its limits are noted as a suggestion below.

**Sizes.** No touched file is near 400 lines:

| File | Lines |
|---|---|
| `SqlConnectorDriver.scala` | 373 |
| `PipelineProposalAnalyze.scala` | 358 |
| `SourceService.scala` | 326 |
| `SqlDirectClaimFixture.scala` (largest new file) | 141 |

**Quality.** The code follows the type-safety, DRY and modularity rules. `envelope` de-duplicates `build` and `buildSql`. There are no inline fully-qualified names, no dead code and no TODOs. The removed `LoggerFactory` import and `log` val have moved with `failureMessage`.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The spec delta is under `openspec/changes/`.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- **PR body: AC3 is narrowed.** Rows 5-7 (create, config edit, the inline-root routes) do not answer 503. They keep the HEL-1964 shapes, by design D4. Say this explicitly in the PR so the owner sees that AC3 was narrowed rather than met everywhere. Also offer the D3/D4/D5 follow-ups, as the design already plans.
- **CLAUDE.md wording.** The paragraph says "can wait N x 10 s (2N on a proposal apply, whose run also takes its own `ClaimBudget.request()`)". This reads as if the run causes the 2N. Per design D3/D5 and the residual spec's resolve count of 2, the 2N comes from the dry run plus the `createSql` re-read, and the run's own budget is added on top (D5). Suggested rewording: "(2N on a proposal apply: its dry run and its create each read; its run then adds its own `ClaimBudget.request()`)".
- **Route-level coverage.** Rows 2-4 are pinned at the service layer: the result is `ServiceError.ServiceUnavailable(SourceRowsBusyMessage, BusyRetryAfterSeconds)`. Only refresh goes through a real bound HTTP server. The 503 + `Retry-After` HTTP mapping is the shared `ServiceResponse` mapping, which other specs already cover, so this is adequate. Design D6 did say "real routes", though.
- **Inventory guard blind spot.** The guard matches only the literal `SqlConnectorDriver.<entry>` and `SqlConnectorDriver` passed as an argument to `build` or `ConnectionTest.run`. An alias such as `val d = SqlConnectorDriver`, or `SqlConnectorDriver` passed as a `ConnectorDriver` to another helper, would escape it. The guard is labelled correctly as a guard, and there is no such use today.
