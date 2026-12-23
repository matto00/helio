## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at worktree HEAD 44937da21425cb58ff242a69e5c07d8a536ac31f (= main; the change dir is untracked).
Paths are under `backend/src/main/scala/com/helio/` unless stated otherwise. I read ticket.md, proposal.md, design.md,
specs/source-read-limits/spec.md, tasks.md, skeptic-design-3.md, the driver brief lines 18-93, and the live code at
every cited site.

### What I verified (with evidence)

**Round-3 change requests**

- **CR 1 (patch-set preview projection): resolved.** `PatchSetPreviewPipelineProjection.scala:89` is a full
  `findByIdOwned` used only for `ds.id`/`ds.name` (`:90`), confirmed. D1 now lists it as the sixth ownership site, the
  Impact list names the file, task 2.1 says "six ownership sites (incl. patch-set preview)", D4 has the "patch-set preview
  of a pipeline create with Outputs, existing root -> 0 (1)" row, and the patch-set scenario says "previewed or applied".
  The expected after-count of 1 projected read is right: preview runs the resolver's `rootSchemas()` (`PatchSetPipelineResolvers:145-151`)
  once, and the projection becomes schema-free.
- **CR 2 (analyze-proposal): resolved.** The spec now reads "validating or applying a pipeline proposal, and previewing
  or applying a patch-set pipeline edit", and says outright that `analyze-proposal` is not covered. Task 1.5 and the
  Planner Notes name `PipelineProposalAnalyze.scala:227`.

**Round-3 notes 1-7: all addressed in substance.** 1: D2 names `SimpleDBIO` inside `ctx.withUserContext`, a forward-only
statement with `setFetchSize`, a `VectorBuilder` fold, no `.as[tuple]`, no `DbContext` entry, user context plus
`owner_id`. 2: the read returns what it saw and refuses busy past the precount (in D2 and the spec). 3: the heap proof
includes a step. 4: D3 now says first-run applies through `pipelineProposalService.apply` (`FirstRunDashboardService.scala:144`).
5: D2 step 1 keeps the fold's request order. 6: Risks accepts the bad-shape fallback, citing HEL-2215 D8. 7: D2 step 2
says the claim inherits the unregistered-sibling wait.

**Fresh review against the code**

- Read counts in D4 match main. Proposal apply with Outputs: `prewrite` -> `dryRun` -> `PipelineRootDryRun.rootSchema`
  `Existing` (`PipelineRootDryRun.scala:35`) = 1; `write` -> `resolveExistingSource` (`ProposalResolveOps:64`) = 1;
  `create` -> `checkRootsReadOnly` (`PipelineCreateWrites:104`) + `lookupOwnedRoots` (`:174`) = 2. That is 4.
  Without Outputs: the dry run reads 1, resolve 1, and simple create `:104` + `PipelineWriteOps.scala:61` = 4. Both match.
- Claim mechanics exist as described. `SchemaUnit.sqlRowsClaim` (`domain/connectors/SchemaUnit.scala:186`) gives a
  zero-wait claim on the unit's pool when the unit is open, and `SqlRowsClaim.default` otherwise. `RowsHold`'s constructor
  (`SourceRowsPool.scala:65`) is public, so `new RowsHold(c.pool, c.budget())` works without widening `newUnit`
  (`SqlRowsClaim.scala:10`, `private[connectors]`). `releasingPhase` is `SchemaUnit.scala:173`.
- D3's premise holds. `upsertInferredSchema` (`infrastructure/persistence/sources/DataSourceWriteOps.scala:147-155`) reads
  the row back schema-free and answers `domainWithSchema(_, schema)` with the written vector.
- Patch-set apply of a pipeline create calls `pipelineService.create` (`PatchSetApplyForward.scala:88-89`). The
  post-create journaling (`PatchSetApplyService.scala:228-235`, `:267`) reads ids only, with no root list. Proposal apply's
  `finishPipeline` reaches the run path (`unit.runClaimBudget()`), which HEL-2215 D8 already charges.
- **Who consumes the root list in create and in the dry run.** In `PipelineCreateTransaction.createTransactional`, the
  root lists feed only `outputNodeSchemas` (`:62`). That value is used only by `buildOutputsAction` (`:67`, `:180-191`).
  `buildStepsAction` takes no schema (its parameters: pipelineId, steps, stepRootIdxs, rootIds, actingUserId).
  `createAction` uses only `ds.name` (`PipelineWriteOps.scala:184-187`). In the dry run, the list is consumed only by
  `checkOutputs` (`PipelineCreateDryRun.scala:34-43`), which folds over `req.outputs`. So a create or dry run that has
  steps but no Outputs consumes no root list at all. See CR 2.
- **Every root-list reader on the covered routes.** I ran `git grep` on `dataSourceRepo.find*`/`findByIdOwnedByInternal`/
  `inferredSchema`/`schemaAtNode` over `services/pipelines`, `services/patchsets`, `services/proposals`,
  `services/assistant` and `services/firstrun`, and read each hit.
  - Covered by D1/D2/D3: `PipelineCreateWrites:104,174`, `PipelineWriteOps:61`, `PipelineRootDryRun:35`,
    `ProposalResolveOps:64`, `ProposalDryRunOps:91`, `PatchSetPipelineResolvers:124` and its `rootSchemas()`,
    `PatchSetPreviewPipelineProjection:89`.
  - Named leftovers: secondaries (`PipelineCreateTransaction:60`, `PipelineCreateDryRun:41`), `StepReferenceChecks:98`,
    `PipelineRootWrites:111`, `FirstRunDashboardService:55`, `PipelineProposalAnalyze:227`.
  - **Not named:** `patchsets/PatchSetOutputResolvers.scala:143` -> `pipelines/PipelineNodeSchemas.scala:36` (and the
    secondary read at `:40`). See CR 1.
  - Not root reads, and outside the pipeline-create scope: `PatchSetDataSourceResolvers:35,58` and
    `PatchSetTargetFingerprint:94` (the target of a dataSource edit), and the `PatchSetUndo*` reads (undo, not
    preview/apply). See note 3.

### Verdict: REFUTE

Two narrow revisions. The plan is otherwise sound and grounded in the code.

### Change Requests

1. **Name the patch-set Output-create root read as a leftover, and widen task 1.5's enumeration so it cannot miss it.**
   - A patch-set `output`/`create` edit is resolved on both preview and apply (`PatchSetOutputResolvers.scala:143`). It
     calls `PipelineNodeSchemas.schemaAtNode`, which reads every root of the target pipeline with
     `findByIdOwnedByInternal(dsId, ownerId)` and uses `_.inferredSchema` (`PipelineNodeSchemas.scala:36`). That is a
     full, uncharged parse of a wide root's stored list, on a patch-set preview/apply path. `:40` reads the secondaries
     the same way.
   - It is not a pipeline-create edit, so leaving it out is defensible under the ticket, and the spec's "patch-set
     pipeline edit" wording does not cover it. But neither proposal.md's non-goals, the Planner Notes nor task 1.5 names
     it.
   - Task 1.5 enumerates only `findByIdOwned`/`findByIdInternal`. A `findByIdOwnedByInternal` (or `findByIdsOwned`/
     `findByIdsInternal`) call site is therefore structurally invisible to the handback list.
   - Required:
     - Add `PatchSetOutputResolvers:143` -> `PipelineNodeSchemas.schemaAtNode:36/:40` to task 1.5's leftover list and the
       Planner Notes.
     - Make 1.5's enumeration cover `findByIdOwnedByInternal`, `findByIdsOwned` and `findByIdsInternal` as well.
2. **Read a root's stored list only when the step has Outputs, not when it has "steps or Outputs".**
   - As shown above, the root list is consumed only by the Output column check: `outputNodeSchemas` ->
     `buildOutputsAction` on create, and `checkOutputs` in the dry run. A steps-only create, proposal or patch-set needs
     no list. Yet D2 ("with steps or Outputs") and the spec ("a dry run or creation with no steps and no Outputs SHALL
     read none") still take a pool claim and a projected read on that path.
   - On a Sleeper root that is about 164 MB claimed and read for nothing. It is also a new busy refusal on a create that
     needs no list.
   - That contradicts the plan's own principle: proposal.md says "never when no steps or Outputs need it", and the spec
     says "A step that needs no column list ... SHALL read none".
   - Required:
     - Gate D2's precount, claim and read on `req.outputs.nonEmpty` (the dry run: Outputs present). A steps-only
       transactional create passes `createTransactional` the D1 schema-free `DataSource`s, so `createAction` still gets
       `name`. `outputNodeSchemas` over empty Outputs is then unused, so skip it or feed it empty lists.
     - Reword the spec's first paragraph to "(a dry run or creation with no Outputs)" and the "A step that needs a root's
       column list (a dry run, or a creation, with steps or Outputs)" sentence to match.
     - Add a D4 row: steps-only transactional create over an existing root, 2 -> 0 full parses, 0 projected reads, no
       claim. Add a matching spec scenario.
     - The heap proof keeps its step and Outputs, as now.
   - If the planner has evidence that a steps-only path does consume the list, cite the line instead and keep "steps or
     Outputs". I found none.

### Non-blocking notes

1. `jsonb_array_length` and `jsonb_array_elements` raise an error on a non-array `inferred_schema`. Run the
   `findByIdForRunInternal`-style shape check before the precount, not only before the read, so the bad-shape fallback is
   reached rather than a SQL error.
2. D3's "`ResolvedSource` carries it" plus "`createPipeline` passes `Map[DataSourceId, Vector[SchemaField]]`": a busy
   REST `fetchError` root passes no list and goes through D2, as D3 says. Make the D4 inline-root row's fixture a
   successful save, so the 0-projected-reads claim is actually exercised.
3. Out of this ticket's scope, but worth naming in the handback for HEL-2239/HEL-2240's owners:
   - `PatchSetDataSourceResolvers:35,58` and `PatchSetTargetFingerprint:94` parse a dataSource edit target's full list on
     patch-set preview and apply.
   - `PipelineStepOwnership.scala:93` parses secondary lists.
