## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 8d6033168141bfa17d09b4e6875b48ca10e7442e (planning artifacts uncommitted in the worktree).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` returned READY (branch `bug/validate-filter-step-configs/HEL-1766`).
- **Engine operators (D1 ground truth)**: `FilterStep.evalCondition` (FilterStep.scala:102-133) matches exactly
  `= != > >= < <= contains "is null" "is not null"`, with `case _ => false`. No `neq` alias. Confirmed.
- **Write-surface coverage via `rawConfigProblem`** (PipelineStep.scala:329-330): callers are
  PipelineStepWriteChecks.scala:53 (create) and :156 (update), both 422; PipelineStepWrites.scala:168 (duplicate);
  PipelineCreatePreflight.scala:157 (single-call create); PipelineProposalService.scala:390 (422); DraftDiff.scala:297
  (400). Patch-set apply and preview use the same checks: PatchSetPipelineStepResolvers.scala:41/155 call
  `stepWriteChecks.checkUpdate/checkAdd`; PatchSetApplyForward.scala:87/93/99 go through `pipelineService.create/updateStep/addStep`;
  PatchSetPipelineResolvers.scala:156 runs `dryRun.preflight`. Single-call create with no steps skips preflight
  (PipelineCreateWrites.scala:76-80), which is fine because there are no steps to check. Shape expansion in the client
  (usePipelineShapeInstantiation.ts:86) and aggregate-tail (usePipelineStepStructure.ts:116) go through `createPipelineStep`,
  so they hit the routes. I found **no client-config path that bypasses `rawConfigProblem`**.
- **Re-save paths that the design does not list**: PatchSetUndoRestorers.scala:106 (`updateStep` with the full inverse
  config) and :140 (`addStep` to re-create a deleted step) send a **stored** config back through the strict check.
  See CR3.
- **Stored config is canonicalised at every write**: PipelineStepRepository.scala:451 (`encodeConfig(kind, typedConfig)`
  on insert), `updateAction` (`encodeConfig(row.op, cfg)`), :1459-1460 (`PipelineStepConfigCodec.encodeConfig`), and
  PipelineDraftWrites.scala:21 ("the stored `config` text is already normalised (decode, then encode)"). `FilterConfig.format`
  is `jsonFormat2`, so only `combinator` and `conditions` are ever stored.
- **Analyze reads re-encoded typed configs, not stored raw text**: PipelineAnalyzeReads.scala:243 and
  PipelineAnalyzeProjection.scala:68 both build `NodeStepInput.config = PipelineStepConfigCodec.encode(s)`. RunConfigGate.scala:20
  does the same. See CR1.
- **`AnalyzeSchemaWarnings` is non-blocking**: confirmed. Its header (AnalyzeSchemaWarnings.scala:21-24) and its call sites
  (PipelineAnalyzeReads.scala:251, PipelineAnalyzeProjection.scala:89, PipelineProposalAnalyze.scala:87) feed only
  `warnings`. `RunConfigGate` and `stepConfigProblem` read `StepConfigValidation` only. It runs for both stored and proposal
  analyze.
- **422 versus the brief's 400**: openspec/specs/pipeline-step-config-rejection/spec.md:4 and :144-150 require 422 for
  strict rejections on step, single-call, proposal and patch-set surfaces, and keep 400 for unparseable configs. Keeping
  422 is correct. DraftDiff still answers 400 (DraftDiff.scala:297-299 via `bad`), and the delta spec misstates that.
  See CR5.
- **Frontend filter editor**: `onFilterChange` (stepCardFieldHandlers.ts:82-87) persists only `{combinator, conditions}`.
  New conditions default to `operator: "="` (FilterConfig.tsx:61). Operator choices are exactly the 9 engine operators
  (FilterConfig.tsx:23-33). The default config is `{combinator:"AND", conditions:[]}` (stepNarrowing.ts:269). The
  draft-save body sends each step's wire config as-is (pipelineDraft.ts:315-319). The wire config is the typed
  re-encoding, and so is the stored text, so `sameConfig` (DraftDiff.scala:284/332) holds for untouched steps.
  Under the planned rejection the editor never writes a rejected config.
- **Server-generated filters**: `SingleRowShape.expandFilter` emits `FilterConfig(...).toJson` after validating operators
  against its **own hand-copied** `SupportedOperators` (SingleRowShape.scala:49-50). These pass today but are a second
  copy. See CR4. FirstRunPlanner emits no filter (no `filter` or `combinator` hit in services/firstrun).
- **MCP docs**: write.ts:392-398 `add_pipeline_step` lists `groupBy`, but the backend kind is `groupby`
  (GroupByStep.scala:54). Many existing specs require `add_pipeline_step`'s **description** to document specific ops:
  - mcp-assert-step-authoring/spec.md:7-8
  - pipeline-date-bucket-op/spec.md:131
  - pipeline-lookup-op/spec.md:133
  - pipeline-string-ops-op/spec.md:141
  - pipeline-union-op/spec.md:106
  - pipeline-upsertsource-editor/spec.md:94-111
  - the generatetext, analyzewithai and convertformat editor specs ("shape documented for the op by `add_pipeline_step`")

  The plan carries no delta for any of them. See CR2.

### Verdict: REFUTE

### Change Requests

1. **D3 and the spec scenario "Stored flat filter reported by analyze" cannot be met, and the design's ground truth is
   wrong about what prod holds.** Every write path stores `encodeConfig(typed)` (PipelineStepRepository.scala:451/1459,
   PipelineDraftWrites.scala:21). A flat `{field, operator, value}` write was therefore stored as
   `{"combinator":"AND","conditions":[]}`. Analyze also reads `PipelineStepConfigCodec.encode(s)`
   (PipelineAnalyzeReads.scala:243, PipelineAnalyzeProjection.scala:68), not raw text. The flat shape is erased at write
   time: no stored row created through the API carries it, and the analyze predicate would never see it. Task 4.3
   ("inserted directly") would certify a state prod cannot contain.
   Required:
   - (a) Correct the Context section. The prod residue of the Nov flat-shape writes is indistinguishable from a
     legitimate empty filter.
   - (b) Decide explicitly what stored analyze reports for that residue. Either drop the stored-flat scenario and say
     why, or add a deliberate non-blocking warning such as "enabled filter with no effective conditions keeps every row".
     Any warning must not fire on the editor's default empty draft in a way that breaks the HEL-1235 design intent;
     state the rule.
   - (c) Keep the stored-`neq` scenario. `neq` survives canonical encoding, so it is detectable. Specify that the
     warning runs on the `NodeStepInput.config` analyze already has. Do not change the text fed to
     `analyzeNodes`/`stepConfigProblem`.
   - (d) Rewrite 4.3 to store the invalid config the way prod would hold it (canonical encoding), not by raw SQL in a
     shape the API could never produce.
2. **Missing spec deltas for the description trim (D4 / task 6.3).** At least these specs require `add_pipeline_step`'s
   description to document an op's config:
   - mcp-assert-step-authoring (:7-8)
   - pipeline-date-bucket-op (:131)
   - pipeline-lookup-op (:133)
   - pipeline-string-ops-op (:141)
   - pipeline-union-op (:106)
   - pipeline-upsertsource-editor (:94-111)
   - pipeline-generatetext-editor (:60), pipeline-analyzewithai-editor (:79) and pipeline-convertformat-editor (:67),
     which name the shape "documented for the op by `add_pipeline_step`"

   The new requirement ("descriptions ... point to the lookup tool") contradicts them, and the conditional "keep inline
   only if the length test passes, otherwise amend" leaves the decision to the executor. Required:
   - Measure now (task 0.3 can run at design time) and decide which docs stay inline.
   - Add MODIFIED deltas to each affected spec in `specs/` so the change is internally consistent.
   - Also state in D4 that the type list uses backend kinds (`groupby`, not the current `groupBy` at write.ts:394). The
     planned fixture-equality test will otherwise fail on, or be bent around, that existing defect.
3. **Undo is an unlisted re-save surface.** PatchSetUndoRestorers.scala:106 (`updateStep` with the full prior config)
   and :140 (`addStep` re-creating a deleted step) re-submit a **stored** config through `rawConfigProblem`. After this
   change, undoing a patch set that edited or deleted a stored `neq` filter will 422. AC4 requires re-saving existing
   pipelines to keep working, or an escalation. Required:
   - Add undo to D3's re-save analysis and decide: accept and disclose with precedent (as for duplicate), or exempt
     restores of a stored config.
   - Add a spec scenario and a test (task 4.3) for the chosen behaviour.
4. **D1 misses a second hand-copied operator set.** SingleRowShape.scala:49-50 keeps its own `SupportedOperators`. That is
   write-time validation for a server-generated filter, and the new pipeline-filter-op requirement says write-time
   validation SHALL derive the set from one source. Add it to D1 and task 1.2: source it from
   `FilterStep.SupportedOperators`, and keep the Set/Vector type difference in mind.
5. **The spec delta misstates draft save's status.** The new pipeline-step-config-rejection requirement says the
   rejection uses "the same status the surface already uses ... (422)" and lists draft save. DraftDiff answers 400
   (DraftDiff.scala:297-299, `bad`), and design D2 says so. Reword so draft save keeps its existing 400 (or state that it
   moves to 422, which would be a contract change). The requirement and the "Invalid filter rejected at draft save"
   scenario must agree.

### Non-blocking notes

- D2 rule 2 hedges on whether the strict decoder already rejects a condition with no `operator`. `FilterCondition` is
  `jsonFormat3` with a required `operator`. The executor should record which layer rejects it today, so the message
  still names `conditions[i].operator`.
- Duplicating a stored invalid filter will now 422 (PipelineStepWrites.scala:168 runs the strict check on stored raw
  text). The design discloses this. Name it in the PR as a behaviour change for existing pipelines.
- A user who opens a stored `neq` filter in the editor sees an operator the Select has no option for. Any edit to that
  step will be refused until the operator is changed. This is intended per D3, but the e2e or a jest test could pin that
  the error is shown, not swallowed.
- The client draft-preview evaluator (frontend/src/features/pipelines/evaluator/steps/filterSort.ts) has its own
  operator switch. It is out of scope, and a candidate for the same seam fixture later.
