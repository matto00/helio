## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: HEAD b4a3078c8666154c50134919db716203d273638a (main plus the untracked change dir). Cwd guard: READY.

### Status of round 1's change requests (checked against the code, not the wording)

- **CR1 (route inventory): partly resolved.** Rows 5 and 7 now carry the right driver-level routes, and row 7 no longer
  claims `POST /api/pipelines`. Two problems remain:
  - D3 names inner methods as budget-creating entry points (new CR1).
  - The route column still omits whole entry paths (new CR2).
- **CR2 (D4 real outcomes): partly resolved.**
  - The apply-201, 400-on-`fieldMapping` and create-discard outcomes now match the code.
  - "Else succeed with `fetchError`" for propose/validate is wrong.
  - Patch-set preview, combined proposals and the assistant tools have no stated outcome (new CR3).
- **CR3 (shared-budget spec off analyze): resolved.** The spec now uses a two-inline-SQL-root propose dry run plus an
  apply case. `ProposalDryRunOps.dryRun:36-41` folds every root without short-circuiting on a `fetchError` (that is a
  `Right`), so a per-read budget gives about 2 x budget and a shared budget about 1 x. The spec can go red.
- **CR4 (red discriminates the claim): resolved.** C1 and D6 require a `sqlResolveHost` count. I confirmed this holds on
  the pooled path too: `SqlPooledAccess.withConnection:40` calls `checkConfigEgress(…resolveHost…)` on every acquisition.
  So refresh and preview also count a connection attempt. Both mutations go red against a held injected pool:
  - "no claim": the read connects, then is refused at the row charge, or fails otherwise.
  - "injected pool ignored": the claim is granted on `shared`, so the read connects.
- **CR5 (risk text, counter-case): resolved.** The Risks section matches the `ClaimBudget` semantics
  (`SourceRowsPool.scala:14-34`).
- **CR6 (`fetch`): resolved.** Row 9 keeps `fetch`, and it is in the guard's allowed set.

### New verification (with evidence)

- **Proposal apply runs its dry run and resolve in one service call (TRUE).** `PipelineProposalService.apply:106-121`
  runs `dryRun(…, chargeFetches = false)` and then `resolveAllRoots`. `validate:90-98` calls `dryRun` as well. The only
  external callers are:
  - `PipelineProposalRoutes:41,50`;
  - `CombinedProposalService.validate:64` and `CombinedProposalService.apply:115`;
  - `AssistantToolExecutor:297`;
  - `FirstRunDashboardService:141` (CSV only).

  Each makes one call. So the outermost methods are `validate` and `apply`, not `ProposalDryRunOps.dryRun`, which is
  inner to both.
- **`PipelineCreateWrites.create` is not outermost on every path.** It is reached through `PipelineService.create:108`
  from two places:
  - `PipelineRoutes:37` (`POST /api/pipelines`);
  - `PatchSetApplyForward.applyOne:87` (patch-set apply, which can carry several pipeline-create ops).

  D3 says it "creates ONE budget on entry". D3 also wants one budget for the whole patch-set apply, with "an explicit
  parameter on the inner methods, no default". `create` cannot be both.
- **Patch-set apply ALSO runs the inline-root dry run.** On apply (`chargeFetches = false`), `PatchSetPipelineResolvers:156-166`
  skips `rootSchemas()` only when preflight returns `None` (no steps or Outputs). For `Some(indices)` it fetches every
  inline root and then `checkOutputs`. Each create later does `createSql` again. So patch-set apply is the same 2N case
  as proposal apply.
  - The resolver context is a class-level `val` (`PatchSetApplyService:77`, `PatchSetPreviewService:45`), so a per-request
    budget cannot live in it. It must be threaded through `PatchSetApplyResolvers.resolveAll` and through
    `applyResolved` → `applyOne` → `PipelineService.create`.
- **Missing entry paths.** These reach row 5 and row 7 but are absent from D1's route column and D3/D4:
  - `POST /api/proposals/validate` and `POST /api/proposals/apply` (`CombinedProposalRoutes:39,48` →
    `CombinedProposalService`).
  - `POST /api/refinements` (`RefinementService:130` → `patchSetPreviewService.preview`).
  - The assistant converse tool loop:
    - `AssistantToolExecutor:297` `propose_pipeline` → `pipelineProposalService.validate`;
    - `:321` → `combinedProposalService.validate`;
    - `:354` → `patchSetPreviewService.preview`.

    One converse HTTP request can make several of these tool calls (`AssistantService:84`, `maxHops`). Under D3 each
    call creates its own budget. The spec's "All such reads made by one HTTP request SHALL share that request's single
    claim deadline" is therefore false for converse as designed.
- **Propose/validate outcome.** `PipelineProposalRoutes:41` answers `ProposalValidateResponse(valid = true)`, and that
  response has no `fetchError` field. When no Output `fieldMapping` depends on the busy root, `dryRun` returns
  `Right(())`, so the client gets `200 {valid: true}` with no busy signal at all. D4's "else succeed with `fetchError`"
  does not describe that.
- **Row 4's seam reachability (OK).** `PipelineProposalAnalyze:278-281` already takes `sqlResolveHost` and `sqlIsBlocked`
  from `sourceService` (Option-guarded). `SourceConfigEditService` is built from `SourceService:64` with the same seams.
  So a `sqlRowsPool` seam on `SourceService` can reach rows 1-7 as D2 says. The null-`sourceService` fallback in analyze
  must fall back to `SourceRowsPool.shared`.
- **No way to inject a short budget.** D6 says "short budget where a 10 s wait is impractical". D3 hard-codes
  `ClaimBudget.request()` at each outermost method, and `request()` is fixed at `SourceRowsRequestWaitSeconds`
  (`SourceRowsPool.scala:30`). Nothing in D2 or D3 gives a spec a way to inject a short budget at those methods.
  `ClaimBudget.requestDeadline(wait)` exists, but nothing reaches it.
- **HEL-1987 C1 still holds.** A `ClaimBudget` is a deadline, not a hold. Every direct read path (the dry-run folds,
  `createRootSources:150-163`, the resolve fold, the analyze fold, the patch-set `applyResolved` loop) is sequential, and
  each read's own unit claims while holding nothing (`SqlConnectorDriver.runGuarded:217-236`). A proposal apply's run
  starts only after its direct reads. Threading one budget across them adds no hold to any wait chain.
- **D4 residual outcomes I re-traced (correct):**
  - the `PipelineCreateDryRun:67-71` 400 message;
  - `resolveInlineRootSourceId` keeping only the id (`PipelineRootWrites:68`), so the `fetchError` is discarded on
    `POST /api/pipelines`, `addRoot` and patch-set apply.

### Verdict: REFUTE

### Change Requests

1. **D3: name the real outermost methods and make the budget-passing rule consistent with them.** Budgets should be
   created in:
   - `PipelineProposalService.validate` and `PipelineProposalService.apply`. `ProposalDryRunOps.dryRun` takes the budget
     as a parameter and creates none.
   - `PipelineService.create`'s route-facing entry (or `PipelineRoutes`). `PipelineCreateWrites.create` /
     `PipelineService.create` take a budget parameter so `PatchSetApplyForward` can pass the apply's budget.
   - `PipelineService.addRoot` and `PipelineService.analyzeProposal`.
   - `PatchSetPreviewService.preview` and `PatchSetApplyService.apply`. The budget is threaded through `resolveAll`,
     because it cannot sit in the class-level `PatchSetApplyContext`, and through `applyResolved` → `applyOne` →
     `PipelineService.create`.

   State that patch-set apply runs the resolver's `rootSchemas()` when the create has steps or Outputs
   (`PatchSetPipelineResolvers:156-166`), so it is a 2N path like proposal apply. Add a shared-budget spec for patch-set
   apply (resolver dry run then create, refused within ONE budget, red at about 2 x budget) to task 1.4 and D6. Without
   it, the "per-read budgets" mutation has no red on that path.
2. **Complete the route column and fix the spec's per-HTTP-request claim.**
   - Add to D1 rows 5 and 7:
     - `POST /api/proposals/validate` and `POST /api/proposals/apply` (combined);
     - `POST /api/patch-sets/preview` and `POST /api/refinements`;
     - the assistant converse tools (`propose_pipeline`, the combined propose tool, patch-set preview;
       `AssistantToolExecutor:297,321,354`).
   - One converse request can run several such tool calls, each with its own budget under D3. Either thread one budget
     per converse turn, or state it as a residual with a reason: the converse request already spans many model calls and
     is not bounded by the 20 s request timeout. Then reword the spec requirement and its scenario from "one HTTP
     request" to the unit D3 actually implements, "one service call".
3. **D4 and task 1.3: give every listed path its real busy outcome.**
   - **Propose/validate:** today's outcome is `200 {valid: true}` with NO busy signal whenever no Output `fieldMapping`
     depends on the busy root (`ProposalValidateResponse` has no `fetchError`). It is the `400` only when one does. Say
     that, and add the silent `200` to the owner escalation beside the create discard.
   - **Missing paths:** state the outcome for patch-set preview and refinement, for combined validate/apply (combined
     apply proceeds to the dashboard phase on top of the `201` blocked pipeline), and for the assistant tool results.
     Add patch-set preview (and combined apply, or a stated reason why it adds nothing over proposal apply) to the 1.3
     residual specs.
4. **Specify how a spec gets a short budget.** D3 hard-codes `ClaimBudget.request()` (fixed at
   `SourceRowsRequestWaitSeconds`). Name the seam, e.g. a `requestBudget: () => ClaimBudget = ClaimBudget.request`
   constructor parameter on each budget-creating service, defaulting to production behaviour. Otherwise, state that
   every route, residual and shared-budget spec runs at the real 10 s, and accept the suite time. Add the seam to task
   2.3.

### Non-blocking notes

- `addRoot` makes exactly one direct read. Listing it among D3's multi-read entry points is harmless, but it does not
  need a shared budget for its own sake.
- Task 1.5 (real-bound refresh) is the only spec that proves the "before 20 s" claim end to end. Keep it at the real
  10 s even if the seam from CR4 is added.
- The D3 escalation to the owner should carry three items together:
  - the new try-only failure mode;
  - the silent `200 {valid:true}` on propose;
  - the create discard on `POST /api/pipelines`, `addRoot` and patch-set apply.
