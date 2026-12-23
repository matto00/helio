## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at worktree HEAD 44937da21425cb58ff242a69e5c07d8a536ac31f (= main; the change dir is untracked).
Paths are under `backend/src/main/scala/com/helio/` unless stated otherwise. I read ticket.md, proposal.md, design.md,
specs/source-read-limits/spec.md, tasks.md, skeptic-design-2.md, and the live code at every cited site.

### What I verified (with evidence)

**Round-2 change requests**

- **CR-B (an existing Sleeper root is always too wide): resolved in design, pending the 1.4 measurement.**
  - D2 replaces "charge a full parse" with a projected read of `jsonb_array_elements`. It states the estimate:
    `heldBytes(656,710, 10,721,855)`. With `SchemaReadLimits.scala:28` (`117*cols + 8*chars + ConstantBytes`) that is
    76.8 + 85.8 + 1 = ~164 MB (~156 MiB). At 1.10 that is ~172-180 MB, inside the 352 MB pool.
  - The estimate is in line with HEL-2215's own measured at-rest vector: archive `design.md` "infer, streamed 110.4 MiB" and
    "apply dry-run phase (schema + written-shape vector) 128.1".
  - C1 in tasks.md now stops when "either Sleeper apply (existing root, inline root) is refused on an empty pool", and when
    the projected read's estimate x 1.10 exceeds 352 MB. Asked for, present.
- **CR-C (claim position): resolved.** I traced each step against the code:
  - Proposal dry run (`ProposalDryRunOps.dryRun:34-52`): preflight, then a serial fold over the roots (inline fetches and
    their waits happen here), then `checkOutputs`. D2 puts the D1 ownership read in the fold, and the precount, claim and
    read after the fold, only when `indices` is `Some`. It runs inside `unit.releasingPhase` (`PipelineProposalService.prewrite:123`)
    and the hold is closed before `write` (resolve, then create). Coherent.
  - Patch-set (`PatchSetPipelineResolvers:154-173`): rootsLoop (ownership), preflight, then `rootSchemas()` (inline fetches),
    then `checkOutputs`. Edits resolve serially (`PatchSetApplyResolvers.resolveAll:52-66`), inside `unit.releasingPhase`
    (`PatchSetApplyService:87,96`). A hold per edit, closed at the end of that edit's check, never spans two waits. Coherent.
  - Create (`PipelineCreateWrites.createWithInlineRoots:117-147`): `createRootSources` (inline SQL/REST creation and their
    waits), then `lookupOwnedRoots` (`:174`), then `createTransactional` (DB only: secondaries, then one transaction). D2
    replaces `lookupOwnedRoots` and so sits after every other wait. It is released when create completes, which is before
    `ProposalCreateOps.finishPipeline:51` takes the run claim (`unit.runClaimBudget()`). Coherent.
  - A refusal is under `InlineSourceCompensation.compensating` (`:125`), and the spec paragraph now says "left behind", not
    "written". The busy-pool scenario with an inline SQL root plus a wide existing root is in the spec.
- **CR-A (patch-set): resolved for the resolver.** D1 names `PatchSetPipelineResolvers:124`, D2 replaces its
  `rootSchemas()` existing-root read, Impact lists the file, D4 has a patch-set row, and the spec has a patch-set scenario.
  The resolver is not the only patch-set preview reader, though: see CR 1 below.
- **CR-D (no steps or Outputs): resolved.** D1 says a dry run with `indices = None` resolves existing roots with the
  schema-free read only, "patch-set likewise". That covers `PatchSetPipelineResolvers:165`, where preview
  (`chargeFetches`) runs `rootSchemas()` with no indices. D4 splits the apply row into with and without Outputs.

**Round-2 notes 1-6:** 1 (wrapper beside `CreateSourceResponse`, `jsonFormat4` untouched) resolved in D3. 2 (static
`ds.inferredSchema`) resolved. 3 (busy `fetchError` passes none) resolved. 4 (`SqlRowsClaim.newUnit` is
`private[connectors]`, `SqlRowsClaim.scala:10`; named for the driver) resolved. 5 (deltas inside a serial suite)
resolved in D4. 6 (`attachRoot:111`, `FirstRunDashboardService:55` in 1.5) resolved.

**The driver's main question: is D2's streamed projection plausible with Slick and Postgres as used here?** Yes, with a
mechanism the design should name (note 1):
- `DbContext.withUserContext` (`infrastructure/persistence/DbContext.scala:50-51`) is `db.run((setUserVar andThen action).transactionally)`.
  Autocommit is therefore off for the action, which is the condition pgjdbc needs to honour `setFetchSize` with a
  cursor-based (portal) fetch. A `SimpleDBIO` that prepares a forward-only statement, sets the fetch size, and folds
  `ResultSet` rows into a `VectorBuilder` runs on that same connection and transaction, so `SET LOCAL app.current_user_id`
  (RLS) still applies. It needs no new `DbContext` entry point. The repo has no Slick streaming of app-DB reads today:
  the only `setFetchSize` is the connector driver `domain/connectors/SqlRowReader.scala:67`, and `DbContext` does not
  expose `db.stream`.
- A plain `sql"...".as[(String, String, Option[Boolean])]` would still materialise a Vector of tuples beside the final
  vector (and, without a fetch size, pgjdbc would buffer every row first). That is roughly 1.5-2x the held vector: still
  under 352 MB for Sleeper, but not the "near the held vector" peak D2 claims. Task 1.4 measures it, and C1 stops if it
  does not fit, so this is a mechanism note, not a soundness gap.
- Everything else D2 relies on happens on the Postgres side: detoasting the jsonb, `jsonb_array_elements`, and any sort
  by ordinality. None of it is JVM heap.
- `->>'name'` unescapes JSON strings exactly as spray does. `jsonb_typeof(v->'nullable') = 'boolean'` maps the same way
  `schemaFieldJsonFormat.read` does (`PipelineAnalyzeService.scala:110-113`: a non-boolean `nullable` reads as `None`). The
  shape guard reuses `findByIdForRunInternal`'s SQL (`DataSourceReadOps.scala:75-79`), which is exactly the set of shapes
  the format reads.

**Every root-reading caller on the covered routes.** I ran `git grep` on `findByIdOwned`, `findByIdInternal`,
`findByIdsOwned` and `findByIdsInternal` in `services` and `api`, then read each hit on a create, proposal or patch-set path:
- Covered by D1/D2: `PipelineCreateWrites:104,174`, `PipelineWriteOps:61`, `PipelineRootDryRun:35`, `ProposalResolveOps:64`,
  `ProposalDryRunOps:91`, `PatchSetPipelineResolvers:124`.
- Listed leftovers: `PipelineCreateTransaction:60` and `PipelineCreateDryRun:41` (secondaries), `StepReferenceChecks:98`,
  `PipelineRootWrites:111`, `FirstRunDashboardService:55`.
- **Not covered and not listed:** `patchsets/PatchSetPreviewPipelineProjection.scala:89` and
  `pipelines/PipelineProposalAnalyze.scala:227`. See CR 1 and CR 2.

### Verdict: REFUTE

### Change Requests

1. **Patch-set preview of a pipeline create still does an uncharged full parse of every existing root, and the plan
   does not mention it.**
   - `PatchSetPreviewService.preview` (`patchsets/PatchSetPreviewService.scala:49-68`) projects each resolved edit. For
     `ResolvedAction.PipelineCreate`, it calls `PatchSetPreviewPipelineProjection.pipelineCreateAfter`
     (`PatchSetPreviewProjection.scala:133-134`).
   - That method's loop calls `ctx.dataSourceRepo.findByIdOwned(DataSourceId(sid), user)` (`PatchSetPreviewPipelineProjection.scala:89`)
     for every existing root, and uses only `ds.id` and `ds.name` (`:90-91`). That is a full, uncharged `rowToDomain`
     parse of the stored list: the ticket's ~390 MiB failure mode on a Sleeper root, on a route that previews the very
     create this change protects.
   - The spec delta's first paragraph says "validating, **previewing** or applying ... a patch-set pipeline edit SHALL check
     that a root ... exists and belongs to the caller without reading that source's stored column list". design.md
     Goals say "on create and on proposal and patch-set validate/**preview**/apply, no uncharged read of a stored root list".
   - As planned, the implementation violates its own spec and goal, the same class of gap as round 2's CR-A.
   - Required:
     - Add `PatchSetPreviewPipelineProjection:89` to D1's ownership sites. It needs only id and name, which
       `withoutSchema` carries. Keep the overlay `isRemoved` check and the 404 message unchanged.
     - Add the file to proposal.md's Impact list and to task 2.1 (six sites, not five).
     - Add a "patch-set preview, existing root" row to D4's parse table (main's count from 1.1, expected 0 full parses
       after), and include preview in the patch-set spec scenario's assertions.
2. **Make the spec's coverage of proposal analysis unambiguous, and list `PipelineProposalAnalyze:227`.**
   - `POST /api/pipelines/analyze-proposal` (`api/routes/pipelines/PipelineRoutes.scala:55-58`) reaches
     `PipelineProposalAnalyze.resolveOneProposalRootSchema`, which does a full, uncharged `findByIdOwned` parse of each
     existing root and genuinely consumes the list (`pipelines/PipelineProposalAnalyze.scala:227-232`).
   - The spec phrase "validating, previewing or applying a pipeline proposal or a patch-set pipeline edit" can be read as
     covering it: analyze is the only pre-apply view of a pipeline proposal. The design neither covers it nor names it in
     task 1.5.
   - It is not an apply step, so a leftover is defensible. Required:
     - Either reword the spec so "previewing" binds only to patch-set edits (for example, "validating or applying a
       pipeline proposal, and previewing or applying a patch-set pipeline edit"), or cover it with D2.
     - If it is left out, name `PipelineProposalAnalyze:227` in task 1.5's leftover list.

### Non-blocking notes

1. **Name the streaming mechanism in D2.** Use a `SimpleDBIO` (or a `ResultSetAction` fold) run inside
   `ctx.withUserContext`, with `setFetchSize` on a forward-only statement and rows folded straight into a `VectorBuilder`.
   Do not use `.as[tuple]`, which buffers a tuple Vector, and do not add a `db.stream` entry to `DbContext`. Also state that
   the precount and the projected read run in user context with the `owner_id` predicate, as `findByIdOwned` does, not in
   system context.
2. **Precount vs read is a TOCTOU window.** The claim must sit between two statements that cannot share a DB transaction.
   A concurrent schema refresh can therefore widen the stored list after the precount. Bound the read to what was claimed:
   for example, the read statement also returns `jsonb_array_length`, and the read refuses busy if the count or characters
   exceed the precount. Alternatively, record the window as an accepted risk in Risks.
3. **The heap proof should include at least one step.** `createTransactional` and the dry run's `checkOutputs` derive node
   schemas from the root list (`PipelineCreateTransaction:62`, `PipelineOutputSchemas.outputNodeSchemas`). A step such as
   a rename or cast can copy a 656k-entry vector outside the claim. An Outputs-on-root-only fixture would not exercise
   that, so give 1.3/3.2's Sleeper apply a step, so that "peak inside its claim" also covers derived node schemas.
4. **D3's "first-run hold no `ResolvedSource`" is inaccurate.** First-run applies through `pipelineProposalService.apply`
   (`FirstRunDashboardService.scala:144`), which resolves `ResolvedSource`s. Its root is an existing CSV `sourceId`, so the
   conclusion (it takes D2) still holds. Correct the wording.
5. **D2 step 1's wording.** "Process inline roots first" could be read as reordering the fold, which would change which
   root's error is reported first. Say that the fold keeps request order (D1 ownership reads and inline fetches
   interleaved as today), and that only the stored-list precount, claim and read move after it.
6. **The fallback to "today's full read" on a bad shape is still an uncharged parse of that document.** This matches
   HEL-2215 D8's accepted behaviour for runs, and the shape can only come from a non-app write. Acceptable, but say so in
   Risks.
7. **Sibling tool calls in a converse hop.** When the request's own unit is not open, D2's waiting claim is not registered
   with `SchemaSiblings`. A concurrent sibling tool call's open unit can therefore hold capacity while this claim waits.
   That is the same bounded wait an inline SQL read already has under HEL-2215 (`SchemaUnit.sqlRowsClaim`, which is
   `SqlRowsClaim.default` when the unit is not open), so it is not new, but D2 should say it inherits it.
