## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: HEAD b4a3078c8666154c50134919db716203d273638a (main plus the untracked change dir). Cwd guard: READY.

### What I verified (with evidence)

- **Is the scope reduction legitimate? Yes, with one caveat (CR3).**
  - The premise holds: every direct call already takes a claim. `SqlConnectorDriver.runGuarded:213-236` builds
    `new RowsHold(SourceRowsPool.shared, ClaimBudget.request())` when `rows == null`. It claims before `withConn`, so
    before any connection.
  - The only gaps are testability (no seam) and the per-read budget. AC1 is met by D1. AC2 explicitly allows "or the
    residual is stated with a reason", and D3 states its reason:
    - about ten entry points;
    - a new try-only busy mode that needs an owner ruling;
    - the work is beyond the triaged effort.
  - The new busy mode is real. With a shared budget, a later read whose budget is already spent is try-only
    (`ClaimBudget.remaining` returns 0, `SourceRowsPool.scala:14-34`). It is then refused if the pool is momentarily
    full, where today it would wait.
  - AC3 (503 on "each such route") cannot hold for create, config edit or the inline-root routes without breaking
    the owner-ruled HEL-1964 shapes. Spec `source-read-limits` "A read-limit refusal answers one status…"
    (spec.md:376-382) keeps those shapes, so the existing spec settles that conflict. This is not a dodge. The
    caveat: the spec must record the residuals rather than leave SHALLs the design knows are false (CR3).
- **D1 driver call sites are complete.**
  - I grepped every `SqlConnectorDriver` reference and every `inferSchemaPooled|executePooled|fetchPooled|.inferSchema(`
    call in `backend/src/main/scala`. The read sites are:
    - `SourceRefreshPreviewOps:39,81`
    - `SourceInferTestOps:17` (and `:60`, the ConnectionTest)
    - `PipelineProposalAnalyze:283`
    - `SourceService:106,251`
    - `SourceConfigEditService:115`
    - the engine `EngineSourceLoadOps:123` (a loader unit)
  - `ProposalStructureOps:80` and `SourceConfigValidation:30-32` only call `validateConfigShape` and `checkConfigEgress`.
  - `DataSourceRefreshOps` and `DataSourcePreviewOps` have no SQL branch.
  - Main has only one `new SourceService` (`ApiRoutesPipelineWiring:119`). Both `PipelineRootDryRun` constructions
    (`PipelineProposalService:102`, `PatchSetApplyTypes:161`) and `configEdit` (`SourceService:64`) take that instance.
    So a `SourceService` seam reaches rows 1-7 as D2 says.
- **D1 routes.** These are correct:
  - `SourcePreviewRoutes:59,103,108`
  - `SourceRoutes:41`
  - `PipelineRootWrites:68`
  - `ProposalResolveOps:71`
  - `PipelineRootDryRun:47`

  One omission: row 8 is also reached by the assistant `test_connection` tool (`AssistantToolExecutor:215`,
  `sourceService.testSql`). It is a no-claim residual, so this is a note only.
- **D4 outcomes, re-traced.**
  - Rows 1-4 go through `SourceReadRefusal.connectorFailure` → `503`. This was verified in rounds 1 and 2, and the code
    is unchanged.
  - Row 5 (`CreateSourceEnvelope.build:48-54`): `Left(err)` → `fetchError`. Row 6 uses the same envelope.
  - The validate `400` naming the root is real (`PipelineCreateDryRun:67-71`), and otherwise the request passes silently.
  - `POST /api/pipelines`, `addRoot` and patch-set apply discard the error: `PipelineRootWrites:68` keeps only the id.
  - Patch-set preview and refinement (`PatchSetPipelineResolvers:156-168`):
    - with `Some(indices)`, fetch errors reach only `checkOutputs`;
    - with `None` on preview, the schemas are fetched and discarded.

    So the edit resolves silently unless an Output depends on the root. D4 is accurate.
- **D3 is accurate.**
  - Each read builds `ClaimBudget.request()` (10 s, `SourceRowsPool.scala:30`), and Pekko's request timeout is 20 s
    (`SourceRowsPool.scala:10-13`).
  - The folds are sequential and do not short-circuit on `fetchError`, so waits add.
  - On apply, the dry run plus create comes to 2 × 10 s, which is at or past the 20 s timeout.
- **HEL-1987 C1 still holds.** The seam changes only where the own unit's pool and budget come from. The claim stays the
  single waiting acquisition, made before `withConn` while the unit holds nothing. Every multi-read path is a sequential
  fold whose units close before the next claim (rounds 1 and 2, re-checked: `runGuarded` closes `own` in `transform`).
- **Mutations — the named discriminator is wrong for most specs (CR1).** `SourceConfigValidation.sql` calls
  `checkConfigEgress(…, sqlResolveHost, …)` (`SourceConfigValidation.scala:32`) BEFORE any read on:
  - create (`SourceService.validateSqlCreate:83-84`, called first in `createSql:87`);
  - the inline-root dry run (`dryRunSqlSchema:247-248`);
  - config edit (`SourceConfigEditService:66`).

  So a spec that asserts "no `sqlResolveHost` call" is red even WITH the claim on rows 5, 6 and 7, and on every
  residual spec (validate, apply, `POST /api/pipelines`, patch-set preview). Only rows 1-4 resolve the host solely at
  connect: `SqlPooledAccess.withConnection:40` and `connect`. Infer and analyze run no egress check before the read.
- **The guard scan is underspecified (CR2).** D6 and task 1.5 say "rows 1-7 and 9 allowed". The guard as written has
  three problems:
  - Row 8 (`SourceInferTestOps:60`, `ConnectionTest.run(SqlConnectorDriver, …)`) is a production reference. It is not
    in the allowed set.
  - Neither is the engine's `EngineSourceLoadOps:123`.
  - Row 9 (`fetch`) has no production caller, so "allowing" it in a main-tree scan is meaningless.

  The match rule is also unstated. A rule like "any `SqlConnectorDriver` reference" also hits the `validateConfigShape`
  and `checkConfigEgress` sites. A rule like `.inferSchema(` misses a new `CreateSourceEnvelope.build(SqlConnectorDriver…)`.
- **The spec delta conflicts with existing requirements (CR3).** The existing spec has three clauses this design
  contradicts:
  - "A load awaited by an HTTP request SHALL wait less than the server's request timeout" (spec.md:442). D3 and D5 state
    this is false today for multi-read requests, and the delta does not carve that out.
  - "That refusal SHALL be a busy refusal on every route that reads a source, for every source kind" (spec.md:450-451).
    This is contradicted by validate's silent `200` and by the create discard.
  - The status requirement says the inline-root routes keep their shape "with the curated message in it … (`fetchError`
    …)" (spec.md:376-382). D4 shows two exceptions: proposal validate and patch-set preview give `200 {valid:true}` with
    no message, and `POST /api/pipelines`, `addRoot` and patch-set apply discard it.

  The ADDED requirement says those routes "SHALL keep them", which inherits text known to be false. Archiving this delta
  would leave SHALLs in the source of truth that this change's own design documents as violated.

### Verdict: REFUTE

### Change Requests

1. **Fix C1's discriminator. It is red-on-green as written.**
   - Replace "count `sqlResolveHost` calls" (tasks.md C1, design D6, proposal) with a per-spec expected count of
     validation-time resolves, and assert the count is exactly that:
     - 0 for refresh, preview, infer and analyze;
     - 1 for create, config edit and each inline-root dry run;
     - on proposal apply, one per `validateSqlCreate` (the dry run and `createSql`).
   - A connection attempt adds one more resolve (`connect` / `SqlPooledAccess.withConnection:40`). The "no claim" and
     "injected pool ignored" mutations then turn each spec red by exactly +1 per read.
   - Alternatively, count connect-time attempts at a seam that validation does not touch.
   - State the expected count in each spec, and record the mutation red per spec (task 1.6, 3.1).
2. **Specify the inventory guard so it can be neither red-on-green nor vacuous.**
   - Name the match rule. For example, a call of `SqlConnectorDriver.(inferSchema|inferSchemaPooled|execute|executePooled|fetch|fetchPooled)`
     or `SqlConnectorDriver` passed as a `ConnectorDriver` argument (`CreateSourceEnvelope.build`, `ConnectionTest.run`),
     in `backend/src/main/scala`.
   - Name the full allowed set as (file, entry) pairs:
     - rows 1-7;
     - row 8 (`SourceInferTestOps` `ConnectionTest.run`);
     - the engine loader site `EngineSourceLoadOps` `fetchPooled`.
   - Either drop row 9 from a main-tree scan, or say the scan covers the test tree too.
   - Record the guard's red under one added call (task 1.5).
3. **Make the spec delta carry the residuals instead of inheriting false SHALLs.** Add MODIFIED requirements, or explicit
   residual clauses in the ADDED requirement:
   - (a) The request-timeout clause of "The rows source reads keep are bounded per instance" (spec.md:442): a request
     whose direct SQL reads are several (proposal validate/apply, patch-set preview/apply, `POST /api/pipelines` with
     several inline SQL roots, an assistant turn) gives each read its own request budget. Its waits can add past the
     request timeout (stated residual, D3/D5).
   - (b) The "busy refusal on every route" sentence (spec.md:450-451), and the inline-root shape text of the status
     requirement (spec.md:376-382), must state the real shapes:
     - proposal validate and patch-set preview/refinement answer `200` with no busy signal unless an Output's field
       mapping depends on the root (then `400` naming it);
     - proposal apply answers `201` blocked with the message;
     - `POST /api/pipelines`, `addRoot` and patch-set apply save the source with an empty schema and drop the message.
   - Reword the delta's "Inline-root routes keep their shapes" scenario to those concrete outcomes, so the residual
     specs in task 1.3 pin a written requirement rather than "whatever it gives today".
   - In design D4/Planner Notes, state that AC3's 503 is met for rows 1-4. Rows 5-7 keep the HEL-1964 owner-ruled shapes
     per that requirement (the reason AC3 cannot apply there).

### Non-blocking notes

- D1 row 8: add the assistant `test_connection` tool (`AssistantToolExecutor:215`) to its "Reached from" column.
- The short-budget specs should assert completion well under 10 s (for example < 5 s). An implementation that ignores
  the injected budget (it keeps `ClaimBudget.request()`) would otherwise still pass them, only slower. Task 1.4 covers
  the real bound but not seam fidelity.
- Task 1.4 "through the bound HTTP server": bind `SourcePreviewRoutes` over a `SourceService` built with the seam, which
  is the existing pattern (`SourceReadLimitSourceStatusSpec:50`). `ApiRoutes` and `ApiRoutesPipelineWiring` do not
  thread the new seam, and the design does not need them to. Say so, so nobody threads it through `ApiRoutes` unasked.
- D3's follow-up should carry the three items together: the try-only busy mode, validate's silent `200`, and the
  create discard.
