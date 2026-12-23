## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at worktree HEAD 44937da21425cb58ff242a69e5c07d8a536ac31f (= main; the change dir is untracked). Paths are
under `backend/src/main/scala/com/helio/` unless stated otherwise. I read ticket.md, proposal.md, design.md,
specs/source-read-limits/spec.md, tasks.md, skeptic-design-4.md, the driver brief lines 18-93, the canonical
`openspec/specs/source-read-limits/spec.md` requirement list, and the live code at every site below.

### What I verified (with evidence)

**Round-4 change requests**

- **CR 1 (schemaAtNode leftover, widened 1.5 search): resolved.** The Planner Notes (design.md:128-133) name
  `PatchSetOutputResolvers.scala:143` -> `PipelineNodeSchemas.schemaAtNode` (`:36` roots via `findByIdOwnedByInternal`,
  `:40` secondaries). Task 1.5 now enumerates `findByIdOwned`/`findByIdInternal`/`findByIdOwnedByInternal`/
  `findByIdsOwned`/`findByIdsInternal` and names `schemaAtNode` explicitly. I confirmed by `git grep` that
  `PatchSetOutputResolvers.scala:143` is the only caller of `schemaAtNode` in `services/`.
- **CR 2 (Outputs-only gating): resolved everywhere it appears.**
  - design.md D1 (:34-36): "A dry run or create with no Outputs (steps or not) resolves an existing root with this read
    only", with the consumer chain cited. D2 (:53): "Per step (create with Outputs; a proposal or patch-set dry run with
    Outputs)".
  - spec.md:8-9: "(a dry run or creation with no Outputs, whether or not it has steps) SHALL read none and take no claim";
    :11: "(a dry run, or a creation, with Outputs)". New scenario "A create with steps but no Outputs over a wide root"
    (:35-38).
  - D4 row "POST with steps but no Outputs, existing root 2 -> 0 (0, no claim)" added; the proposal-without-Outputs row
    is 4 -> 0 (0).
  - proposal.md: "Where a column list is needed (create, or a proposal or patch-set dry run, with Outputs) ... With no
    Outputs, no list is read."; task 2.1: "dry runs and creates without Outputs (steps or not) read no list and take no
    claim".
  - Re-checked the premise in code: `PipelineCreateTransaction.scala:62` feeds `nodeSchemas` only to
    `buildOutputsAction` (:67); `buildStepsAction` (:66) takes no schema; `PipelineWriteOps.createAction` uses only
    `ds.name` (:171-176); `PipelineCreateDryRun.checkOutputs` (:34-44) is the dry run's only root-list consumer and
    folds over `req.outputs`. Patch-set preview's `Right(None)` branch (`PatchSetPipelineResolvers` ~:158) discards the
    schemas, so routing it through the Outputs-gated helper drops a read and changes no answer.
- **Note 1 (shape check before precount): resolved.** design.md:53-55 runs the `findByIdForRunInternal`-style check
  first in both precount and read; I confirmed that check exists at `DataSourceReadOps.scala:75-78`.
- **Note 2 (inline-root fixture save succeeds): resolved.** Both inline rows in D4 now say "inline root whose save
  succeeds".
- **Note 3 (other-owner leftovers): resolved.** `PatchSetDataSourceResolvers:35,58`, `PatchSetTargetFingerprint:94`,
  `PipelineStepOwnership:93` are named for the HEL-2239/HEL-2240 owners.

**Fresh review against the code**

- Claim mechanics exist as described: `SchemaUnit.sqlRowsClaim` (`domain/connectors/SchemaUnit.scala` ~:186),
  `releasingPhase` (~:173), the public `RowsHold` constructor (`SourceRowsPool.scala:65`), `WeightedReadPool.capacity`
  (`DefaultReadPools.scala:24`), `SchemaReadLimits.heldBytes` (`domain/engine/SchemaReadLimits.scala:28`),
  `StoredSchemaTypeWarnings` (the WARN path the factored per-element read must match).
- The dry-run release point is real: `PipelineProposalService.scala:123` runs `dryRun` inside `unit.releasingPhase`;
  patch-set apply runs `resolveChecked` inside it (`PatchSetApplyService.scala:87,96`). The helper closes its own hold
  regardless, so this is belt-and-braces.
- D4's read counts re-derived from code: proposal apply = dry run `PipelineRootDryRun.scala:35` (1) + resolve
  `ProposalResolveOps` `resolveExistingSource` (1) + create `:104` and `:174`/`PipelineWriteOps:61` (2) = 4;
  patch-set preview with Outputs after = `rootSchemas()` only (rootsLoop and the projection become D1) = 1; patch-set
  apply after = resolver dry run (1) + `pipelineService.create` (1) = 2. Matches the table.
- Proposal apply after create: `finishPipeline` (`ProposalCreateOps.scala:58-115`) uses only `ResolvedSource`
  fields (kind, fetchError, responseForClient) and submits through `unit.runClaimBudget()`; no root-list read there.
- Every `inferredSchema` consumer in `services/{pipelines,patchsets,proposals,firstrun,assistant}` (git grep) is either
  covered (D1/D2), a named leftover, or a non-apply analyze read.
- The ADDED requirement's title does not collide with any existing requirement in the canonical spec.
- AC trace: "reads what it needs ... without an uncharged full schema parse (or charges it)" -> D1 + D2 + D3;
  "heap proof at the HEL-2215 test heap" -> tasks 1.3/3.2 with C1 stop points. Covered.

### Verdict: CONFIRM

The round-4 change requests and notes are resolved in substance, not just in wording. I found nothing that would make
the build wrong or leave the acceptance criterion unmet.

### Non-blocking notes

1. **A badly shaped stored list now succeeds on ownership-only paths.** Today `findByIdOwned` throws in
   `schemaFieldsColumnType` for a malformed `inferred_schema`, so a simple create over such a root fails. With D1's
   schema-free read, it succeeds. The spec's "SHALL produce exactly ... today" (spec.md:27) is then technically false
   for that case, though only a non-app write can produce it. The executor should either run the shape check in the D1
   read too (falling back as `findByIdForRunInternal` does), or state the divergence in the PR and in design Risks.
   Either is acceptable. Don't leave it unstated.
2. **Dedupe roots by id in `StoredRootSchemas`.** If one request names the same existing source as two roots, the
   precount sum should count it once, and the read should run once, to keep "at most once per step". Otherwise the
   estimate double-counts and could refuse too wide when the list itself would fit.
3. Schema-free `DataSource`s reach `PipelineOutputSchemas.outputNodeSchemas` on the steps-only transactional path
   (empty `inferredSchema` per root). That is harmless because no Output consumes it. Skipping the call when
   `req.outputs.isEmpty` would make it explicit and avoid confusing a reader.
4. `PipelineStepOwnership.resolveSecondarySourceSchemas` still runs inside `checkOutputs` and `createTransactional`
   (secondaries, a named non-goal). The heap proof's fixture should keep secondaries small, or the measured peak will
   include an uncharged parse unrelated to this change.
