## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD b4a3078c8666154c50134919db716203d273638a (main + the untracked change dir).

### What I verified (with evidence)

- **The own-unit claim exists (orchestrator claim: TRUE).** `SqlConnectorDriver.scala:213-236`: `runGuarded` builds
  `new RowsHold(SourceRowsPool.shared, ClaimBudget.request())` when `rows == null`, claims
  `SourceReadLimits.sqlClaimBytes(maxRows, reserve, caps.budgetBytes)` via `claimAndOpen` before `withConn` (so before
  any connection), and closes the unit in `transform`. The busy outcome is `SqlRowsBusyException(SourceRowsBusyMessage)`,
  which `failureMessage` (line 265) turns into the curated text.
- **Busy maps to 503 on rows 1-4 (TRUE).** `SourceRefreshPreviewOps.scala:39-44` (refresh) and `:80-86` (preview),
  `SourceInferTestOps.scala:17-18` (infer) and `PipelineProposalAnalyze.scala:283-284` (analyze-proposal) all go through
  `SourceReadRefusal.connectorFailure`. That function answers `ServiceUnavailable(msg, BusyRetryAfterSeconds)` when
  `isBusyError` holds, and `SourceReadLimits.scala:100` includes `SourceRowsBusyMessage`.
- **Driver call-site inventory (D1).** I grepped every `SqlConnectorDriver` reference in `backend/src/main/scala`. There
  are 8 read call sites: `SourceRefreshPreviewOps:39,81`, `SourceInferTestOps:17` (infer) and `:60` (ConnectionTest),
  `PipelineProposalAnalyze:283`, `SourceService:106` (createSql envelope) and `:251` (dryRunSqlSchema), and
  `SourceConfigEditService:115`. The engine's `EngineSourceLoadOps:123` always passes a non-null hold for SQL
  (`loadRowsWithStats` makes `newRunHold` when the hold is null, and only image is excluded). No generic dispatch exists:
  `ConnectorRegistry` aggregates metadata only, and `ConnectorDriver[_]` is used only by `CreateSourceEnvelope.build`
  and `ConnectionTest.run`, both reached with `SqlConnectorDriver` only from the sites above. The assistant reaches SQL
  reads only through the patch-set resolver and apply. MCP reaches them only through the HTTP routes. I found no
  background (non-request) caller. **At the driver call-site level D1 is complete. At the route/request level it is
  not** (CR1).
- **The unpooled `fetch` has no production caller (TRUE).** It is, however, the abstract `ConnectorDriver.fetch`
  (`ConnectorDriver.scala` trait, line ~169), and three test specs call it. It cannot be deleted without the trait
  change D2 rules out (CR6).
- **C1.** Every direct read path is sequential: the analyze fold (`PipelineProposalAnalyze:203`), the dry-run folds
  (`ProposalDryRunOps:37`, `PatchSetPipelineResolvers:144`), `PipelineCreateWrites.createRootSources:155` and the
  proposal `resolveSource` fold all use `foldLeft`. The engine never calls `SourceService`. A run that the same request
  starts begins only after these folds complete, and its units are closed before the route returns. I found no path
  where a direct read waits while its own request holds a rows unit. A shared `ClaimBudget` is a deadline value, not a
  hold, so D3 does not break C1.
- **`ClaimBudget` semantics** (`SourceRowsPool.scala:14-34`, `DefaultReadPools.scala:36-60`). The request budget is an
  absolute deadline fixed at construction. After it passes, `acquire` gets `maxWait <= 0` and becomes try-only: it is
  granted if the claim fits and no aged waiter exists, and refused at once otherwise.
- **HEL-1987 archive.** D5 already names "analyze-proposal, dry run, … both proposal-apply routes" as request-bound units
  that "share ONE absolute claim deadline per request". tasks.md 2.6 confirms that the SQL refresh/preview/infer route
  specs were never written and that "the SQL driver's direct callers keep `SourceRowsPool.shared`". `SourceRowsSqlSpec`
  already exercises the claim at the driver level on an injected pool through a real localhost database (lines 47-59
  assert `resolves.get shouldBe 0`).

### Judgment on D3, D5 and D6

- **D3 is correct and necessary, but the design aims it at the wrong path and misstates its cost.**
  - It is necessary on the paths where a refused read does NOT short-circuit:
    - `dryRunSqlSchema` returns `Right(InlineDryRunSchema(empty, Some(err)))`, so the propose/validate/patch-set dry-run
      folds continue to the next root.
    - `createSql` returns a `CreateSourceResponse` with `fetchError`, which `createRootSources` and `resolveSource` also
      continue past.
    - So today a full pool costs N x 10 s (dry run), or 2N x 10 s (apply: dry run then create). That passes Pekko's 20 s
      timeout once N >= 2, or N >= 1 on apply. The client then gets the generic 503 while the server goes on and persists
      sources plus a blocked run.
  - On analyze-proposal the fold short-circuits on the first `Left` (`PipelineProposalAnalyze:206`). One budget or many
    gives the same outcome and the same time there.
  - The design's cost statement ("whose earlier read waited most of the 10 s") is inaccurate. The deadline counts all
    elapsed wall time from budget creation: earlier reads' query time (up to 30 s each), inserts, and preflight. After
    10 s, every later claim is try-only.
- **D5 is honest as a residual.** HEL-1987 D5's rule covers the run's own claims, not the direct reads made before it.
  The listed routes are slightly off, though: `POST /api/pipelines` does not start a run.
- **D6, as written, cannot be made red on two counts** (CR3, CR4).

### Verdict: REFUTE

### Change Requests

1. **Complete the route/request-level inventory (D1 route column, D3, D4).** `createSql` (D1 row 5) is reached from more
   than `POST /api/sources`:
   - proposal apply (`ProposalResolveOps.scala:71`);
   - `POST /api/pipelines` inline roots (`PipelineCreateWrites.createRootSources:155` → `PipelineRootWrites.scala:68`);
   - `POST /api/pipelines/:id/roots` (`PipelineRootWrites.addRoot:95`);
   - patch-set apply (`PatchSetApplyForward.scala:87` → `pipelineService.create`), which the assistant and refinement
     reach.

   Row 7 wrongly lists "pipeline create inline roots": `POST /api/pipelines` runs no `PipelineRootDryRun`. Only proposal
   propose/validate/apply (`ProposalDryRunOps`) and the patch-set resolver (`PatchSetPipelineResolvers:144`) do. D3's
   list of multi-read entry points must name each real fold: `ProposalDryRunOps.dryRun`, `ProposalResolveOps` resolve,
   `PipelineCreateWrites.createRootSources`, the patch-set resolver plus apply-forward (which can carry several
   pipeline-create ops in one request), and analyze. It must also say where each one's budget is created.
2. **Make D4 and the spec's "Create keeps its shape" scenario state the real route outcome of each path.** I traced
   these outcomes; none is "the envelope with `fetchError`" except `POST /api/sources` and the config PATCH:
   - **Propose/validate:** when an Output's `fieldMapping` descends from the busy root, the answer is `400` "could not
     read the source schema (<busy message>)…" (`PipelineCreateDryRun.scala:67-71`). That is a transient refusal
     answered as a 400 with no `Retry-After`.
   - **Proposal apply:** a persisted pipeline with a blocked/unrunnable run, `201`
     (`ProposalCreateOps.scala:71-80`).
   - **`POST /api/pipelines` and `addRoot`:** the `fetchError` is silently discarded. `resolveInlineRootSourceId` maps
     the response to its id only, so the source is created with an empty schema and the response carries no busy
     signal at all.
   - **Patch-set apply:** the same, through `pipelineService.create`.

   For each path, either keep the outcome as a stated residual with a reason (HEL-1964 kept the inline-root shapes), or
   fix it here. Add both the propose-400 and the silent discard to the owner escalation alongside D3. Specs for rows
   5-7 must pin the route outcome, because the AC says "on each such route", not only the service shape.
3. **Move the shared-budget spec (task 1.4, spec scenario "Several direct reads in one request share one deadline") off
   analyze-proposal.** Its root fold stops at the first `Left`, so with the pool held full a per-call-budget mutation
   gives the identical outcome and time, and the spec cannot go red. Pin the shared budget where reads do not
   short-circuit: a propose (or patch-set preview) dry run with two inline SQL roots against a held pool must finish
   within ONE budget (red: about 2 x budget with per-read budgets). Optionally add an apply case (dry run plus create).
   If analyze is kept, the case must let root 0 succeed after consuming most of the budget and then re-hold the pool for
   root 1.
4. **Make each route spec's red discriminate the claim, not just the busy text.** The existing SQL specs read a real
   localhost database (`SourceRowsSqlSpec`, `admitLocalhost`). With the own-unit claim removed (mutation 3.1), a read
   against a full pool would still connect and then fail busy on its first row charge, because `RowsAccount.charge` →
   `grow` → `tryGrow` is refused. Status plus message would stay green. Every row 1-7 route spec must also assert that
   no connection was attempted during the wait: count `sqlResolveHost` calls, as `SourceRowsSqlSpec:58` does. The red
   must be recorded per route, not once.
5. **Correct the D3 risk text and the escalation framing.** The shared deadline consumes all elapsed time since the
   budget started: earlier reads' query time (up to `SqlReadTimeoutSeconds` = 30 s each), inserts and preflight, not
   only waits. Past it, later claims are try-only: refused at once if the claim does not fit or an aged waiter exists,
   granted if it fits. The escalation should also present the counter-case, the strongest argument FOR D3: today a
   full pool turns a 2-root dry run, or any inline-SQL apply, into Pekko's generic 503 while the server goes on and
   persists sources and a blocked run.
6. **Task 2.2 / D1 (`fetch`).** `fetch` is the abstract `ConnectorDriver.fetch`, and three test specs call it
   (`SqlConnectorDriverSpec:172`, `SqlConnectorGuardSpec:170`, `SqlReadLimitSpec:124`). Deleting it needs a trait
   change, which D2 forbids. Resolve the "confirm or delete" now: keep it, list it in D1 as a trait member with no
   production caller (so it takes the default shared pool and a request budget), and include it in the guard scan's
   allowed set.

### Non-blocking notes

- The premise "no route spec can hold it full" is overstated: a spec could hold `SourceRowsPool.shared` itself. The seam
  is still the right call, since a global pool held full would interfere with other suites in the same JVM. Say that
  instead.
- Task 1.6 (connection test unaffected by a full pool) passes before and after the change. Label it a guard, not a red
  spec.
- D5 names "pipeline create" as starting a run. `POST /api/pipelines` does not submit one (no `submit` in
  `PipelineCreateWrites` or `PipelineService`). The residual applies to proposal apply and any run route.
- The D2 overload-or-adapter choice for `CreateSourceEnvelope` is left to the implementer. Either works. Prefer a SQL
  overload, which avoids re-implementing `metadata`, `testConnection` and `fetch` in an adapter.
- The guard spec (D6) is a source scan. Keep it labelled a guard; the per-route specs carry the proof.
