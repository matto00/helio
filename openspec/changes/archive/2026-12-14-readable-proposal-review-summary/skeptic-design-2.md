## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 792eedfc374f16c0d4e0d53023f97d35e6a11de1 (change dir untracked; artifacts: ticket.md, proposal.md,
design.md, specs/proposal-review-summary/spec.md, tasks.md).

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` -> `READY ... branch=feature/readable-proposal-review-summary/HEL-2042`.
- Context line counts match the tree (`wc -l`): ProposalReview.tsx 227, ProposalReviewPage.tsx 256,
  CombinedProposalReview.tsx 158, page 179, PipelineProposalSummary.tsx 214, PipelineProposalReview.tsx 83, page 165,
  PatchSetReview.tsx 212, PatchSetReviewPage.tsx 287, createSummary.ts 38.
- Round-1 CR2 is fixed in substance. `ProposalReviewPage.tsx:66-90` fills `outputs` only on the demo path. On the real
  path, `ProposalReview.tsx` prints `panel.outputId` (~136) and shows "Bound Output not found" (~65). D2a/D2b now load
  the list and gate the warning. `fetchAllOutputs` and `selectAllOutputsStatus` exist (`outputsSlice.ts:65,397`), and
  `allStatus` takes the values idle/loading/succeeded/failed (~229-237). The rejected case only sets `allError`, with no
  toast in the slice.
- Round-1 CR1 is fixed. The schema (`dashboard-proposal.schema.json`) marks `fieldMapping`, `aggregation`, `label` and
  `unit` as `deprecated: true`. It marks `chartType`, `xAxisLabel`, `yAxisLabel`, `seriesColors` and `sort` as "Legacy
  field, decoded but never applied". D3 lists all nine, and so does the spec's Noise requirement. `config` is treated as
  passthrough, which matches the schema.
- Round-1 CR3 is fixed at the top level (D1 `referenceKind`, references never dropped). Round-1 CR4 is fixed for
  one-level shapes, and D1 now carries the no-identical-row invariant. Round-1 CR5 is fixed (D5 `describeCreate` takes
  the index; the `at step ${after.nodeStepId}` UUID is at `createSummary.ts:20`).
- The shared formatter API in D1/D2 matches `shared/resourceNames/index.ts`: `createNameIndex`, `mergeNameIndexes`,
  `EMPTY_NAME_INDEX`, `entriesFromProposal`, `entriesFromPatchSet`, `resourceLabel`, `resourceBareName`, `kindNoun`,
  `fieldLabel`, `isNoiseField`, `formatScalar`, `looksLikeId`, `redactSecrets` and `selectStoreNameIndex`.
  `selectStoreNameIndex` reads `sources.items` and `outputs.allItems`. `entriesFromProposal("pipeline")` returns `[]`,
  which is harmless.
- The e2e route is feasible. `ProposalHandoff.tsx` navigates with router state to all four routes (lines 39, 61, 84,
  106), and `e2e/support/hel2039-chat-latest.ts` and `hel2041-tool-steps.ts` exist.
- **The pipeline-route trade-off (driver's question) is acceptable.** Sources are loaded only by context-specific
  screens (`ResourceContextList.tsx:93-96`, the pipeline/source pages and the palette), and the review route loads
  nothing but connectors (`PipelineProposalReviewPage.tsx:59-65`). So without a fetch, an existing-source root on that
  route often reads "An existing data source". The degradation is safe on every count:
  - It never prints an id, so the Noise requirement holds.
  - The source is a reference, not a proposed change.
  - The id stays in Show details.
  - The spec scenario "An existing source root" explicitly allows the fallback.
  - The trade-off is recorded in design Risks and in proposal Impact as a driver instruction tied to HEL-2154.
  
  I do not treat it as an AC1 miss.

### Verdict: REFUTE

### Change Requests

1. **Nested values can still put raw UUIDs in the default view (D1 `formatFieldValue`).** The D1 rules name references
   and turn id-shaped values into "an id" only for top-level entries of `summaryFields`. `formatFieldValue` renders one
   level deeper: "a plain object of scalars → k: v with fieldLabel keys", and "an array of flat objects → each item
   rendered from its scalar values". Its signature takes an `index`, but none of its rules uses it, so the design can be
   read two ways. Real shapes that would leak:
   - A join/union/lookup step's `config.secondaryInput = {kind: "source", dataSourceId: "<uuid>"}`
     (`pipelineStepConfigs.ts:20-21`). The pipeline review's `summaryFields(step.config)` would render
     "Kind: source, Data source: <uuid>".
   - A patch-set panel create's `after.config = {outputId: "<uuid>", ...}`. This is the most common patch-set create.
     D5 runs `summaryFields(after)`, so the uuid prints under "Config".
   - Persisted `config.controls[]` items carrying an `id`. These print through the array-of-flat-objects rule.
   
   Required: state in D1 that `formatFieldValue` applies the same rules at every level it renders:
   - drop bookkeeping keys;
   - render reference keys as names via the index, else as the type phrase;
   - render id-shaped values under a non-reference key as "an id".
   
   Add jest cases:
   - `secondaryInput` with a source UUID, named and unnamed;
   - a panel-create `after.config.outputId` UUID, named;
   - a control item with an `id`.
   
   Each case asserts the UUID is absent.

2. **The tasks contradict the design on mutations.** design.md Testing lists ten mutations, (a)-(j). Mutations (g)-(j)
   guard exactly the round-1 fixes: the rebinding, the inert list, the false "not found", and the no-identical-row
   invariant. tasks.md 6.1 says "Mutations (a)-(f)", so an executor following the tasks would skip the four that matter
   most. Change 6.1 to (a)-(j).

3. **Depth contradiction.** D1 sets `changedFieldPaths` `maxDepth = 4`, while design Risks says "`changedFieldPaths`
   depth 3". Make the two agree.

4. **The panel fields to show are under-specified (D3).**
   - D3 lists the applied fields as `content`, `url`/`imageUrl`, `orientation` and `config`, and omits `controls`.
     `controls` are applied on output panels (HEL-1193; schema `controls` and the frontend `ProposalPanel.controls`).
     State the rule as a subtraction instead: every panel field except the inert nine, `title`, `type`, `layout` and the
     bound `outputId` (each shown by its own row). That way `controls` (and any later applied field) show.
   - The frontend `ProposalPanel` (`features/dashboards/types/proposal.ts`) has no `config`, `dataSourceId`,
     `aggregation` or `sort`. D3 needs `config` and the form's `dataSourceId` to render, and its test sets all nine inert
     fields. Say whether the type is extended to mirror the schema (my recommendation) or whether the test casts.

5. **Task coverage gap.** Task 2.1 lists only `formatFieldValue` and `fieldPathLabel`. Add `isBookkeepingField` and
   `referenceKind` (D1, `fields.ts`), and include them in task 2.2's `index.ts` export step and task 2.3's README update.

### Non-blocking notes

- D2b: the "Loading…" text on an output row reads oddly if the Outputs fetch stays idle (no dispatch, e.g. a test store).
  The page test should pin that the dispatch happens.
- The combined and dashboard page test stores will need the `outputs`, `sources`, `pipelines` and `connectors`
  reducers. These are already noted in the Planner Notes.
- The 2x2 width/theme e2e matrix per kind is heavy for shard weight. Folding themes into one test per kind is the right
  instinct.
