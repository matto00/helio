## Context

See proposal.md (Why). Ground truth, verified on main 8d6033168:

- Engine: `FilterStep.evalCondition` (`backend/.../domain/steps/FilterStep.scala`) matches `=`, `!=`, `>`, `>=`, `<`,
  `<=`, `contains`, `is null`, `is not null`; anything else is `case _ => false` (so `neq` matches nothing).
  `FilterConfig.decode` reads only `combinator`/`conditions`; a flat config decodes to empty conditions and
  `FilterStep.apply` keeps every row. `requiredConfigProblems` checks only the combinator.
- The Spark path (`SparkJobSubmitter.applyStep`, not live, HEL-202) interpolates the operator into SQL text.
- Write surfaces already share one strict hook: `PipelineStep.rawConfigProblem(kind, raw)` =
  `validateRawConfig` (also read by analyze/run gates) `orElse writeConfigProblem` (HEL-1436 D4: write-only, so
  stored configs keep analyzing/running). Callers: `PipelineStepWriteChecks` (create/update, 422),
  `PipelineStepWrites` duplicate (422, HEL-1476), `PipelineCreatePreflight` (single-call), `PipelineProposalService`,
  `draft/DraftDiff` (400, skips untouched steps via `sameConfig`). The spec `pipeline-step-config-rejection` fixes 422
  as the strict-rejection status.
- Run gate: `RunConfigGate` and `ProposalStepRules` read `PipelineAnalyzeService.stepConfigProblem` →
  `StepConfigValidation`. Anything added there makes scheduled/auto runs SKIP a stored pipeline.
  `AnalyzeSchemaWarnings` is non-blocking by construction (nothing in the verdict or run gate reads it).
- MCP: `add_pipeline_step` (`helio-mcp/src/tools/write.ts:389`) documents 19 kinds; `filter`, `rename`, `groupBy`,
  `cast`, `aggregate`, `splittext`, `extractheadings`, `chunkbytokencount` have no config doc at all. HEL-617 (text
  ops) is still open. `AssistantStepSchemas` hand-copies the filter operator list.
- Storage canonicalises (skeptic r1 CR1): every write stores `encodeConfig(typed)` (PipelineStepRepository.scala:451,
  :1459; PipelineDraftWrites.scala:21) and `FilterConfig` is `jsonFormat2`, so a flat `{field, operator, value}` write
  was stored as `{"combinator":"AND","conditions":[]}`. Analyze and the run gate also read the re-encoded config
  (PipelineAnalyzeReads.scala:243, PipelineAnalyzeProjection.scala:68, RunConfigGate.scala:20). An unknown operator
  string survives re-encoding; the flat shape does not.
- Stored data: the shared dev DB (read-only count, 2026-12-02) has 102 filter steps, all `{combinator, conditions}`,
  operators `>=` (100) and `!=` (1), one empty `conditions`; zero would be rejected. The lane DB has no seed (no
  persona data until instantiated), so it holds zero filters. Prod was not queried. Any prod residue of the Nov flat-shape
  writes is an ordinary empty filter, indistinguishable from the editor's default draft; any prod `neq`-style operator
  is still stored and detectable. D3 keeps both running unchanged.

## Goals / Non-Goals

Goals: reject invalid filter configs at every write; surface stored ones in analyze without behaviour change; an
untruncated, backend-pinned per-type config lookup for agents. Non-goals: as proposal.md, plus no change to the
tolerant read decoder and no new HTTP endpoint.

## Decisions

**D1. One operator set, owned by the engine.** Add `FilterStep.SupportedOperators: Vector[String]` and make
`evalCondition` dispatch through it (an operator outside the set short-circuits to `false` before the match, so the
set and the match cannot drift: a test evaluates every member against a satisfying row and expects `true`).
`AssistantStepSchemas`, `SingleRowShape` (its own hand-copied `SupportedOperators: Set`, SingleRowShape.scala:49, used
to validate the shape's server-generated filter; skeptic r1 CR4) and the Spark path read the same val. No `neq` alias: the engine never treated it as `!=`.
Alternative (accept aliases) rejected: it changes evaluation semantics of stored rows.

**D2. Write-time rejection via `writeConfigProblem`.** Override `FilterStep.companion.writeConfigProblem(raw)` (not
`validateRawConfig`, not `requiredConfigProblems`, both of which the analyze/run gates read). It rejects, first match
wins, with path-naming messages built only from our own vocabulary:
1. a top-level key outside `{combinator, conditions}`: name it only if it is one of `field`/`operator`/`value` (our
   vocabulary, the observed flat shape) — "filter config must be {combinator, conditions: [{field, operator,
   value}]}; `operator` belongs inside conditions[]" — otherwise state a count of unexpected keys, never the key;
2. `conditions[i]` with no `operator` (or a non-string one, if the strict decoder does not already catch it);
3. `conditions[i].operator` not in `SupportedOperators`: echo the token only when it is at most 32 characters and
   printable, otherwise omit it; always list the supported operators.
Drafts stay valid (empty conditions, missing combinator, empty field, unary without value). Every surface already
routes through `rawConfigProblem`, so its existing status and step locator apply unchanged: 422 for step create,
update, duplicate, single-call create, proposal apply and patch-set apply/preview; 400 for draft save (DraftDiff's
`bad`, unchanged; moving it to 422 would be a contract change and is not made). Skeptic r1 traced every write
surface to `rawConfigProblem` and found no bypass; the executor still records the file:line list as evidence.
Status: the brief said 400; the repo spec requires 422 for this category, so we keep 422 (a 400 stays reserved for an
unparseable config) and say so in the PR.

**D3. Stored invalid filters: warn, never block.** Add an `AnalyzeSchemaWarnings` code `invalid-filter-config` that
runs the same predicate as D2 over the `NodeStepInput.config` analyze already holds (the re-encoded text; the text fed
to `analyzeNodes`/`stepConfigProblem` is not changed). Emitted for stored and proposal analyze alike. For a stored step
it can only ever fire on the operator rules (the flat shape is erased at write, see Context); for a proposal it sees
the client's raw text, so it also reports the flat shape. Not added to `StepConfigValidation`, so `RunConfigGate`,
scheduler, auto-run, manual run and load are unchanged.
Stored flat residue: no warning. It is byte-identical to the editor's default `{combinator:"AND", conditions:[]}`
draft, which HEL-1235 deliberately does not warn on, and a "keeps every row" warning would flag every new filter
step the editor creates. Disclosed in the PR as unrecoverable residue; a follow-up candidate if the owner wants it.
Re-save and restore paths (skeptic r2): DraftDiff keeps untouched steps; step update without `config` skips
validation. Restoring previously stored state is never refused (repo rule: PatchSetUndoRestorers.scala:175, HEL-1313;
DraftDiff.scala:379, HEL-1733 D12; `LayoutWritePolicy`/`OutputConfigWritePolicy.RestorePriorStored`). The write-only
`writeConfigProblem` (this change's filter check, and today's `CastStep.writeConfigProblem`, CastStep.scala:147,
HEL-1436 D4, its real precedent) breaks that rule on four restore surfaces, so they are exempted:
- patch-set undo: PatchSetUndoRestorers.scala:106 (`updateStep`, prior config) and :140 (`addStep`, deleted step);
- patch-set apply rollback: PatchSetApplyRollback.scala:160-166 (`updateStep`) and :253-266 (`addStep`); a refused
  compensation there marks the edit `unrecoverable` and would permanently drop a legacy filter step;
- draft-save undo: DraftRestore.scala:47 `saveCore(..., DraftSaveMode.Restore)` → DraftDiff `validatedConfig`.
Mechanism: a `StepConfigWritePolicy` (`ClientWrite` default | `RestorePriorStored`) whose restore value is
`private[services]`, as `LayoutWritePolicy.RestorePriorStored` is (LayoutPolicy.scala:16; `OutputConfigWritePolicy`'s is
not private, so only the layout policy is the model), threaded from those callers into `PipelineStepWriteChecks.checkAdd`/`checkUpdate` and DraftDiff
(restore mode). `RestorePriorStored` runs `validateRawConfig` only (a stored config that analyze/run already refuse,
e.g. an unparseable compute expression, is still refused, unchanged) and skips `writeConfigProblem`. Not reachable from
any route or body. This also fixes the same latent issue for `cast`; the PR says so.
Same-as-stored tolerance: a step update whose supplied config's PARSED RAW JSON equals the stored config's parsed
JSON (DraftDiff `sameConfig` semantics, DraftDiff.scala:332; never a tolerant decode/re-encode before comparing,
because a flat `{field, operator, value}` decodes and re-encodes to the stored empty filter and would slip through)
skips `writeConfigProblem` (e.g. an MCP `update_pipeline_step` that flips `enabled` and echoes the config).
Hops (skeptic r3): undo/rollback → `PipelineService.addStep`/`updateStep` → `PipelineStepCreate.addStepReporting` /
`PipelineStepWrites.updateStep` → `PipelineStepWriteChecks.checkAdd`/`checkUpdate`; each gets a defaulted `ClientWrite`
parameter (as `DashboardService.update` does with `LayoutWritePolicy`) so route call sites are untouched. DraftDiff
receives the existing restore signal (`allowExplicitIds`, DraftDiff.scala:381) in `normalizeSteps`/`validatedConfig`.
Duplicate (PipelineStepWrites.scala:168) creates a new step, not a restore: it keeps running `rawConfigProblem` and
refuses a legacy invalid filter with 422, exactly as it refuses a legacy invalid cast today (HEL-1476 D1). Disclosed.
Alternatives B (analyze validation error, so scheduled/auto runs skip) and C (runs fail) change existing pipelines'
behaviour and need an owner decision; not taken.

**D4. MCP config docs: a lookup tool, plus a pointer inside the visible prefix.** Measure first (task 0.3): each
step-writing tool's description length, and the client limit cited from a primary source (Claude Code is believed to
cap MCP tool descriptions at 2048 characters; verify, never assume). Record both as evidence.
Add `helio-mcp/src/tools/stepTypeDocs.ts`: `STEP_TYPE_DOCS: Record<kind, string>` keyed by BACKEND kinds (`groupby`,
not the `groupBy` that write.ts:394 lists today; `PipelineStepKind.All` matches exactly, so `groupBy` is a wrong kind
name agents would send), holding today's per-type text moved verbatim from `write.ts` plus new entries for the eight
undocumented kinds, written from each step's codec. Add a read-only tool `describe_step_type({type})` returning the
entry as its result (an unknown type errors with the known list).
Every description that documents step configs (`add_pipeline_step`, `update_pipeline_step`, `propose_pipeline`,
`analyze_pipeline_proposal`, `create_pipeline`, combined/patch-set tools: enumerate) is rebuilt as a short PREFIX
(backend type list plus "call describe_step_type for any type's full config contract") followed by the same per-type
docs it carries today, built from `STEP_TYPE_DOCS`. Nothing an existing spec requires a description to document is
removed (mcp-assert-step-authoring, pipeline-date-bucket-op, -lookup-op, -string-ops-op, -union-op,
-upsertsource-editor, and the generatetext/analyzewithai/convertformat editor specs stay satisfied, so no MODIFIED
deltas are needed); existing description seam tests (e.g. `computeExpressionDescription.test.ts`) keep passing. A
truncating client still sees the prefix and the pointer.
Pinning: a backend spec writes `shared-test-fixtures/pipeline-steps/step-type-contract.json` (authorable kinds from
the registry, filter operators from `SupportedOperators`, combinators) and asserts the file equals it (the
`compute-expression-functions.json` pattern). A helio-mcp test asserts: `STEP_TYPE_DOCS` keys equal the fixture's
kinds; the `filter` entry contains every fixture operator and the `{combinator, conditions}` shape; every step-writing
description's prefix (through the pointer) fits within the cited limit; and the type list names fixture kinds only.
Alternative (trim descriptions to the prefix only) rejected: it contradicts nine existing specs. Alternative (backend
endpoint serving docs) rejected: larger surface, and the MCP deploy is the owner's either way.

**D5. HEL-617.** Covered once STEP_TYPE_DOCS documents `splittext`/`extractheadings`/`chunkbytokencount` from their
codecs; the PR says so.

## Risks / Trade-offs

- [An agent-written invalid filter in prod stays wrong] → analyze warning names it; owner can fix; a follow-up can
  decide on B/C with prod numbers.
- [Trimming descriptions hides docs from clients that never call the lookup] → the description names the tool
  explicitly and keeps the type list; HEL-1069-style seam tests pin wording.
- [Warning text echoes stored input] → same no-echo message builder as D2.

## Migration Plan

No migration. Backend and helio-mcp deploy independently; old helio-mcp keeps working against the new backend.

## Planner Notes

- Self-approved: 422 over the brief's 400 (repo spec; draft save keeps its existing 400); warn-not-block for stored
  configs (no run/load change); restore paths exempt from the write-only check (repo rule HEL-1313/HEL-1733 D12, so
  undo/rollback keep working: AC4 met without an escalation); duplicate of a legacy invalid filter 422s, as cast does
  (HEL-1476 D1), disclosed; docs live MCP-side pinned by a backend fixture, descriptions keep their content behind a pointer prefix.
- Skeptic r1 (REFUTE) CR1-CR5 addressed in Context, D1, D2, D3, D4 and the specs. Skeptic r2 (REFUTE) CR1-CR3
  addressed in D3 (restore policy, four surfaces, corrected precedent) and the specs/tasks.
- Follow-up candidates (to triage at delivery, not filed here): `chartOptions.bar.stacked` unchecked on `add_output`;
  concise `get_workspace_context` drops step configs; whether runs should refuse stored invalid filters (B/C); a
  "filter keeps every row" warning for prod flat-shape residue; the client draft-preview evaluator's own operator
  switch (`frontend/.../evaluator/steps/filterSort.ts`) joining the seam fixture.
- Sibling lanes HEL-547 (source routes, `helioApi.ts`), HEL-1771, HEL-597: do not touch their files.
