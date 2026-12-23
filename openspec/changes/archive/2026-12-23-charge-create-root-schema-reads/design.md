## Context

See proposal.md (Why). Main 44937da21, paths under `backend/src/main/scala/com/helio/`:

- Every stored-list read goes through one mapper, `schemaFieldsColumnType` (`DataSourceRepository.scala:251`):
  jsonb text -> `parseJson` (spray AST) -> `Vector[SchemaField]` via `schemaFieldJsonFormat.read`
  (`PipelineAnalyzeService.scala:94-116`: `name`, `type` canonicalised with `canonicalizeLegacy`, unknown -> `string` plus
  a WARN, optional `nullable`). HEL-2215 measured this parse on a stored Sleeper list at 375.3-389.8 MiB, over the 352 MiB
  pool before any margin (archive `design.md:39`).
- Readers on the create/apply paths (counts on main, confirmed by skeptic-design-2): create `checkRootsReadOnly:104`
  (ownership only), `PipelineWriteOps.create:61` (id, `name`), `lookupOwnedRoots:174` (list used only to validate: name,
  type); proposal dry run `PipelineRootDryRun.rootSchema` `Spec.Existing` (`:34-35`, read even with no steps or Outputs,
  `ProposalDryRunOps:37-47`); `ProposalResolveOps.resolveExistingSource:63-67` (id, kind); `ProposalDryRunOps.
  validateSourceReference:90-91` (ownership); patch-set preview/apply `PatchSetPipelineResolvers:124` (ownership) and its
  `rootSchemas()` (`rootDryRun.rootSchema`, list).
- HEL-2215 tools: `withoutSchema`/`domainWithSchema`; `findByIdForRunInternal`'s SQL shape check and
  `StoredSchemaTypeWarnings`; `SchemaUnit.sqlRowsClaim`; `RowsHold.claim` (one waiting claim per hold, capped at capacity)
  and `grow`; `SchemaReadLimits.heldBytes = 117*columns + 8*chars + 1 MiB`.
- An inline REST save gets back the written `Vector[SchemaField]` (`upsertInferredSchema` -> `domainWithSchema(_, fields)`,
  `DataSourceWriteOps.scala:147-155`); today it is dropped.

## Goals / Non-Goals

Goals: on create and on proposal and patch-set validate/preview/apply, no uncharged read of a stored root list, no root
read twice in a step, and a Sleeper-sized existing root still accepted on an empty pool. Non-goals: proposal.md;
`findByIdOwned` stays; its other callers go to the 1.5 list.

## Decisions

### D1. Ownership-only reads take no column list

One owned schema-free read in `DataSourceReadOps` (user context + `owner_id`, on `withoutSchema`). Used by
`checkRootsReadOnly`, `PipelineWriteOps.create`, `resolveExistingSource`, `validateSourceReference`,
`PatchSetPipelineResolvers:124`, `PatchSetPreviewPipelineProjection:89` (patch-set preview, id and name only). A dry run or create with no Outputs (steps or not) resolves an existing root with this read only:
only the Output column check consumes a root list (`PipelineCreateTransaction:62` feeds only `buildOutputsAction`;
`buildStepsAction` takes no schema; `createAction` uses `ds.name`; the dry run's `PipelineCreateDryRun.checkOutputs`).

### D2. A needed stored list is a streamed projection, read once after one claim

A full parse of a Sleeper list cannot fit the pool, so charging it would refuse every Sleeper create (skeptic-design-2
CR-B). Instead, a new read in `DataSourceReadOps` builds the `Vector[SchemaField]` straight from SQL rows,
`jsonb_array_elements(inferred_schema) WITH ORDINALITY` projected to `name`, raw `type` and `nullable`, streamed with a
bounded fetch size and ordered by ordinality, so neither the jsonb text nor a spray AST nor a buffered result set exists in
the JVM. Each element goes through one shared function factored out of `schemaFieldJsonFormat.read` (canonicalise,
unknown -> `string` + the same WARN), so the vector equals today's parse; a shape the projection cannot map (the
`findByIdForRunInternal` check fails) falls back to today's full read, which fails exactly as today. Its peak is expected
near the held vector: Sleeper `heldBytes(656,710, 10,721,855)` = 76.8 + 85.8 + 1 = about 164 MB; task 1.4 measures it.
Mechanism: a `SimpleDBIO` run inside `ctx.withUserContext` (already `.transactionally`, so autocommit is off and the
Postgres driver uses a cursor), a forward-only statement with `setFetchSize`, rows folded straight into a `VectorBuilder`;
never `.as[tuple]` (buffers a tuple vector) and no new `DbContext` streaming entry. The precount and the read both run in
user context with the `owner_id` predicate, as `findByIdOwned` does. The read also returns the column count and name
characters it saw; if they exceed the precount (a concurrent refresh widened the list), it stops and refuses busy.
Per step (create with Outputs; a proposal or patch-set dry run with Outputs). Within each precount and read, the
`findByIdForRunInternal`-style shape check runs FIRST (`jsonb_array_length` raises on a non-array), and a bad shape
goes straight to the fallback:
1. The root fold keeps request order exactly as today (D1 ownership reads and inline fetches interleaved, so the first
   error reported is unchanged); only the existing roots' stored-list work moves after it: one SQL precount each (column
   count, total name characters; nothing materialised), summed.
2. Sum > `pool.capacity`: refuse too wide at once. Else build ONE `RowsHold` from `unit.sqlRowsClaim`'s pool and budget
   (needs `SqlRowsClaim.newUnit` visible or `new RowsHold(c.pool, c.budget())`; named for the driver) and make ONE
   acquisition, LAST in the step: after every other wait of the step, so the request never holds this claim while waiting
   for another. Zero-wait if the unit is open; else a SQL read's single waiting claim, which (like an inline SQL read's
   today) is not registered with `SchemaSiblings`, so it inherits that same bounded wait beside a sibling tool call's
   open unit in a converse hop. Not granted: busy, naming no root.
3. Read each list once; close the hold exactly once when the step ends on every outcome: a dry run's inside its
   `releasingPhase` before the write phase, create's when create completes. Create's step runs after inline sources are
   created; a refusal there is compensated by `InlineSourceCompensation`, so nothing is left behind.
One shared helper (`StoredRootSchemas`, `services/pipelines`) does steps 1-3 for create, the proposal dry run and the
patch-set dry run, replacing the per-root `Spec.Existing` read. Rejected: charging a full parse (always too wide on
Sleeper); `unit.schemaCharge()` (schema claim without inference); one hold per root (hold-and-wait).

### D3. A root this request wrote passes its written list through

- `CreateSourceEnvelope` returns the written list BESIDE the response (an internal wrapper), not as a field of
  `CreateSourceResponse` (`jsonFormat4`, `SchemaShells.created`'s `copy` and case-class equality stay as they are). A
  busy `fetchError` save has no list: pass none, and D2 reads the (empty) stored list.
- SQL inline roots take the list from their save the same way; static roots take `ds.inferredSchema` from `createStatic`.
- `ResolvedSource` carries it; `ProposalCreateOps.createPipeline` passes `Map[DataSourceId, Vector[SchemaField]]` to
  `PipelineService.create` (internal parameter, default empty, never from a body); `resolveOneRootSourceId` returns the
  id and the optional list; `createRootSources` collects it; `addRoot` ignores it.
- No equality check: it is the list `upsertInferredSchema` wrote; create consumes `name` and `type` (task 2.3 shows
  `analyzeNodes`/`OutputFieldMappingCheck` ignore `nullable`). REST lists are already charged on the request's unit;
  SQL/static are uncharged today (HEL-2215 non-goal) but already live, so passing them allocates nothing.
- Patch-set apply and assistant tools hold no `ResolvedSource`; first-run applies through
  `pipelineProposalService.apply` (`FirstRunDashboardService.scala:144`), whose root is an existing CSV `sourceId`, so its
  `ResolvedSource` carries no written list. All of these existing roots take D2.

### D4. Proof

- Parse counter: an `AtomicLong` in `schemaFieldsColumnType`'s read and one in D2's projected read, package-private;
  first shown to move on a direct `findByIdOwned`. Asserted as deltas inside one serial suite.
- Expected full parses before -> after (and projected reads after), red on main first, committed raw `.txt`: simple POST
  2 -> 0 (0); POST with Outputs, existing root 2 -> 0 (1); POST with steps but no Outputs, existing root 2 -> 0 (0, no
  claim); POST with Outputs, inline root whose save succeeds 1 -> 0 (0); proposal apply with Outputs, existing root
  4 -> 0 (2: dry run, create); without Outputs 4 -> 0 (0: dry run, resolve, simple create's two); proposal apply, inline
  root whose save succeeds 2 -> 0 (0); patch-set apply with Outputs, existing root 4 (counted on main, `red-evidence/t11-counts-main.txt`) -> 0 (2);
  patch-set preview of a pipeline create with Outputs, existing root 3 (counted on main) -> 0 (1). Every other row matched main as written.
- Claim specs (open unit, pool without room): transactional create, proposal apply and patch-set apply over an existing
  wide root succeed on main, refused busy after, nothing left behind, pool restored; two roots summing > capacity: too
  wide; an inline SQL root plus a wide existing root on a busy pool: no hold-and-wait, one refusal.
- Heap proof at HEL-2215's test heap (`-Xmx1536m`, 256 MiB other live data, production `SourceRowsPool.shared`): a whole
  proposal apply with at least one step (e.g. a rename or cast, so derived node schemas copied from the root list are
  measured too) and Outputs over an existing Sleeper-sized stored root, and the inline-root Sleeper apply, before and
  after. After: each peak inside its claim; both applies succeed on an empty pool.
- Mutations: drop the claim, restore a full parse, drop a release, drop the pass-through: each turns a spec red.

## Risks / Trade-offs

- [The projected read's Sleeper peak x 1.10 does not fit 352 MB] -> C1 stop: escalate (owner may accept the refusal).
- [A stored list whose shape the projection cannot map falls back to today's full, uncharged read] -> accepted, as HEL-2215
  D8 accepted it for runs: only a non-app write can produce that shape.
- [Derived node schemas (a step's projected output) copy the root list outside the claim] -> the heap proof includes a
  step; if its peak leaves the claim, C1 stop.
- [A create or apply over a very wide existing root now waits for or is refused pool capacity] -> intended; in the PR.
- [Shared helpers with HEL-2239/HEL-2240: `SchemaReadLimits`, `SqlRowsClaim`/`RowsHold` visibility, `DataSourceReadOps`,
  `schemaFieldJsonFormat` (factored read), `CreateSourceEnvelope`] -> listed in the PR and the handback.
- [`SourceReadLimits.scala` 386, `PipelineService.scala` 380, `PipelineProposalAnalyze.scala` 362] -> split past ~400.

## Migration Plan

No migration, no API change. Rollback is a revert.

## Planner Notes

- Round 3 answers skeptic-design-2 CR-B (projection instead of charging a full parse), CR-C (claim last, compensation),
  CR-D (patch-set covered), CR-A (no list read without Outputs) and notes 1-6. Round 5 answers skeptic-design-4:
  Outputs-only gating, the `schemaAtNode` leftover, the widened 1.5 search, shape check before precount.
- Out of scope, listed in 1.5: `resolveSecondarySourceSchemas`, `StepReferenceChecks.scala:98`,
  `PipelineRootWrites.attachRoot:111`, `FirstRunDashboardService.build:55`, `analyze-proposal`
  (`PipelineProposalAnalyze.scala:227`, a propose-time read, not an apply), a patch-set Output-create edit's
  `PatchSetOutputResolvers.scala:143` -> `PipelineNodeSchemas.schemaAtNode` (`:36` roots via `findByIdOwnedByInternal`,
  `:40` secondaries; an existing pipeline's node, not a create root), and for the HEL-2239/HEL-2240 owners
  `PatchSetDataSourceResolvers:35,58`, `PatchSetTargetFingerprint:94`, `PipelineStepOwnership:93`; non-apply readers.
