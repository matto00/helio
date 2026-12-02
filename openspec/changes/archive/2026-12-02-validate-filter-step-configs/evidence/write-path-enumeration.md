# Task 0.1: every client write path for a step config (HEL-1766), verified on main 8d6033168

All line numbers are `backend/src/main/scala/com/helio/...`. Every path funnels through `PipelineStep.rawConfigProblem`
(`domain/model/PipelineStep.scala:329`, = `validateRawConfig orElse writeConfigProblem`); no bypass was found.

| Surface | Reaches rawConfigProblem at | Status | Policy after this change |
|---|---|---|---|
| step create `POST /pipelines/:id/steps` | `PipelineStepCreate.scala:29` -> `PipelineStepWriteChecks.checkAdd` :46/:53 | 422 | ClientWrite |
| step update `PATCH /pipeline-steps/:id` | `PipelineStepWrites.scala:31` -> `checkUpdate` :124 -> `checkUpdateConfig` :156 | 422 | ClientWrite; same-as-stored (parsed raw JSON equal) skips writeConfigProblem |
| step duplicate | `PipelineStepWrites.scala:168` | 422 | ClientWrite (new step, not a restore; refuses a legacy invalid filter like cast, HEL-1476 D1) |
| single-call `POST /pipelines` | `PipelineCreateTransaction.scala:136` -> `PipelineCreatePreflight.checkStep` :157 (insert at :152) | 422 | ClientWrite |
| first-run / shapes (server generated) | same `PipelineCreateTransaction` path | 422 | server steps use only engine operators (SingleRowShape reads `FilterStep.SupportedOperators`) |
| proposal validate (propose / apply_pipeline_proposal / combined) | `PipelineProposalService.scala:390` | 422 | ClientWrite |
| patch-set apply (forward) | `PatchSetApplyForward.scala:93/:99` -> `pipelineService.updateStep/addStep` | 422 | ClientWrite |
| patch-set apply + preview resolve | `PatchSetPipelineStepResolvers.scala:41/:155` -> `checkUpdate/checkAdd` | 422 | ClientWrite |
| patch-set create-pipeline edit (inline steps) | `PipelineCreatePreflight` (HEL-1402) | 422 | ClientWrite |
| draft save `POST /pipelines/:id/draft/save` | `draft/DraftDiff.scala:297` (`validatedConfig`), untouched steps skipped by `sameConfig` :332 | 400 (unchanged) | ClientWrite |
| patch-set undo (edit/delete) | `PatchSetUndoRestorers.scala:106` (`updateStep`), :140 (`addStep`), :145 (position fix-up, no config) | 422 today for cast | RestorePriorStored |
| patch-set apply rollback | `PatchSetApplyRollback.scala:161` (`updateStep`), :259 (`addStep`), :266 (position, no config) | marks `unrecoverable` | RestorePriorStored |
| draft-save undo | `draft/DraftRestore.scala:47` `saveCore(..., DraftSaveMode.Restore)` -> `DraftSaveService.scala:84` -> `DraftDiff.plan(..., mode.restoring)` | 400 | RestorePriorStored (the `restoring` flag already reaches DraftDiff) |

Not write paths for a client config: analyze/run gates (`RunConfigGate`, `StepConfigValidation.validateStepConfig`) read
`validateRawConfig` only; `PipelineRunBackfill`, `PipelineRootWrites` read steps and write none.

Storage canonicalises every write (`encodeConfig(typed)`), so a flat `{field, operator, value}` was stored as
`{"combinator":"AND","conditions":[]}`; only the unknown-operator string survives re-encoding (design Context).

Facts found while enumerating that differ from the design text:
- `PipelineStepKind.Authorable` excludes the legacy `groupby` (`GroupByStep.scala:95`), so the contract/lookup covers the 26
  authorable kinds, not `groupby`; the old `add_pipeline_step` list named `groupBy`, which is neither authorable nor a valid kind spelling.
- A condition with no `operator` is already rejected by the existing strict decoder (`StepCodecUtil.typedArray` raises a
  type mismatch), so rule 2 of D2 is belt and braces.
