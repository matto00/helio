## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (worktree HEAD; the change dir is untracked). Artifacts: ticket.md,
proposal.md, design.md, tasks.md, specs/request-name-limits/spec.md, skeptic-design-1.md, skeptic-design-2.md, and the
driver brief p2221.txt. All code reads below are under backend/src/main/scala/com/helio.

### What I verified (with evidence)

Round-2 change requests:

- **CR1 (422 vs 400): addressed, and it holds against the code.** D7 now takes option (a). ticket.md AC2, the spec
  requirement and its scenarios (headers 400; rename 422; duplicate 422), task 1.3 ("the D7 status per route") and D7 agree.
  I re-read every status D7 cites:
  - `UnprocessableEntity`: PipelineStepWriteChecks.scala:54 (create) and :163 (update); PipelineCreatePreflight.scala:158;
    ProposalStructureOps.scala:161; PipelineStepWrites.scala:169 (duplicate).
  - `BadRequest` through `bad()`: DraftStepConfigs.scala:15,51.
  - Inline `BadRequest`: DraftPreviewStepDecoder.scala:27-30.
  - ServiceResponse.scala:138 maps BadRequest to 400 and :144 maps UnprocessableEntity to 422. Both go through the plain
    `ErrorResponse` fallthrough at :111.
  - The non-step families already answer bad bodies with 400:
    - REST create: SourceService.scala:124-160, where `SourceConfigValidation.rest` gives `BadRequest`.
    - Config edit: SourceConfigEditService.scala:61,80,86.
    - Static dataset: DataSourceService.scala:264-287.
  The `StepConfigErrorResponse` correction stands.
- **CR2 (duplicate step): addressed.** D2 lists PipelineStepWrites:168 and states that duplicate refuses a legacy step with
  422, citing HEL-1476 D1. The code comment at :164-166 says the same. C1 and the spec scenario agree, and task 1.3 adds the spec.
- **CR3 (draft-save client ids): addressed in principle.** D6 is now written as decided and includes draft save. Task 2.8
  adds the check and the DraftDiff:163 `groupBy` replacement. See note 1 for a gap in that list.
- **Choke point and policy split: re-checked.** `rawConfigProblem` (PipelineStep.scala:329-330) is reached only through
  `StepConfigWritePolicy.ClientWrite` (:19) and the direct callers above. `RestorePriorStored` (:20) calls only
  `validateRawConfig`. Patch-set undo and rollback pass `RestorePriorStored` explicitly (PatchSetApplyRollback.scala:162,261;
  PatchSetUndoRestorers.scala:122,156). The draft-save undo passes it too (DraftStepConfigs.scala:27). Two more paths skip the
  check, and both agree with D3:
  - An update whose config equals the stored one runs as `RestorePriorStored` (PipelineStepWriteChecks.scala:157).
  - Draft save keeps an unchanged config (DraftStepConfigs.scala:35-36).
- **Decodes before the check are safe only because of D3.** `PipelineCreatePreflight.run` runs `laneChecks` (:35), which
  decodes every step config at :128 before `checkSteps` reaches `rawConfigProblem` at :157. `PipelineStepOwnership.scala:44`
  also decodes. D2's "before any hashed collection is built" therefore holds in pipeline create only through D3's
  conditional TreeMap in `StepCodecUtil.stringMap`. Task 5.2's mutation of the TreeMap branch covers this.
- **Search for sites both rounds missed.** I grepped `Map[String` in api/protocols and api/routes, and `.fields.map` /
  `.fields.collect` / `convertTo[Map` in services, domain and api.
  - Every caller-named map is already in D5. That covers the REST and proposal `headers`/`parameters`, rename/cast,
    `fieldMapping` (OutputFieldMappingCheck:24, OutputConfigValidation:205), ColumnSchemaInference:26,33, and the
    draft-preview `lanes`/`sources` (capped).
  - Dataset row writes are positional (`RowWriteRequest(rows: Vector[Vector[JsValue]])`, `RowPatchRequest.data`), so they
    are not a site.
  - The user-preferences `fields` (UserPreferencesRoutes.scala:36-47) is a spray TreeMap, and `keySet.diff` on it is not
    quadratic.
  - `FormSubmitRequest.values` is a JsObject and is covered by D5's FormSubmission row.
  - The `validateRawConfig`/`writeConfigProblem` overrides build no hashed collection of config names, apart from
    `AnalyzeWithAiConfig:71` `distinct`, which D4 already lists.
- **The shared constants exist as D1 and D7 cite them.** In domain/engine/SourceReadLimits.scala:
  - `MaxSameHashNames` = 8 (:153);
  - `HeaderSameHashPrefix` (:157) and the `isHeaderRowLimit` prefix match (:161-162);
  - `tooManySameHash` (:174).
- **No placeholders, TODOs or contradictions remain between proposal, design, tasks and spec**, apart from the notes below.

### Verdict: CONFIRM

### Non-blocking notes

1. **DraftDiff has three more mutable `groupBy` calls over caller ids that D6 and task 2.8 do not name.** These are
   DraftDiff.scala:206 (`all.groupBy(_.key)`, step ids and clientIds, the uncapped collection), :285
   (`created.groupBy(_.parentStepId)`) and :329 (`all.groupBy(_._2)`). The same-hash check covers them through D6. The
   bucket-sharing case does not, and the spec requirement promises that case. D4's general rule ("every such call ... is
   changed") and task 1.1's "report any site missing" already require them. Task 1.1's enumeration must list them, and
   task 2.8 should treat :163 as one example, not the whole list.
2. **D6 leaves the client-id status for pipeline create and proposals as "named in task 1.1".** The code already settles it:
   duplicate-clientId refusals are `BadRequest` (400) at PipelineCreatePreflight.scala:147 and ProposalStructureOps.scala:136.
   Use 400 there.
3. **The spec's 422 list includes "proposals" and "pipeline create" as whole routes, but those routes also answer 400.**
   For example, a proposal's inline REST source `headers` go through the source validation (400), and client ids get 400
   (note 2). D7's rule picks the status of the check that finds the problem, which is unambiguous. The boundary specs should
   pin 400 for a proposal's inline-source headers and 422 for a proposal's step config.
4. **Risks says "the next write refuses it". That is not true for a write that leaves the config unchanged.**
   PipelineStepWriteChecks.scala:157 and DraftStepConfigs.scala:35-36 let an unchanged legacy config through, and that is
   correct under D3. Reword the risk to "the next write that changes the config, or a duplicate, refuses it".
5. **D8 measures "a run" of a stored config green "in milliseconds".** Risks says a per-row rename or cast on such a config
   is still costly. Have the run probe measure the decode and plan cost (or use rows that do not carry the renamed columns),
   so the green figure does not contradict the accepted residual.
