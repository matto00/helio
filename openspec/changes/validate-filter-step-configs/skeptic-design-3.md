## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 8d6033168141bfa17d09b4e6875b48ca10e7442e (planning artifacts uncommitted in the worktree).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/validate-filter-step-configs/HEL-1766`.
- **r2 CR1 (undo semantics)**: resolved. Option (a) was chosen: restore paths are exempt. The false "atomic 422 undo" text is
  gone from D3 and from the spec.
- **r2 CR2 (missing restore surfaces)**: resolved. Draft-save undo (DraftRestore.scala:47) and apply rollback
  (PatchSetApplyRollback.scala:160-166, :253-266) are listed with a decision, a spec scenario and task 4.6. Task 0.1 now
  enumerates restore and compensation callers.
- **r2 CR3 (precedent)**: resolved. D3 cites `CastStep.writeConfigProblem` (CastStep.scala:147, HEL-1436 D4).
- **Mechanism feasibility**: the mechanism works, but it has more hops than D3 names.
  - Undo and rollback call `PipelineService.addStep`/`updateStep` (PipelineService.scala:260-267).
  - Those call `PipelineStepCreate.addStepReporting`/`PipelineStepWrites.updateStep` (:26, :30).
  - Those call `checks.checkAdd`/`checkUpdate` (PipelineStepWriteChecks.scala:46, :124).
  - The only `rawConfigProblem` calls on this chain are PipelineStepWriteChecks.scala:53 and :156. The repository layer
    has none.
  - A defaulted policy parameter, as `DashboardService.update` does with `LayoutWritePolicy` (DashboardService.scala:212),
    keeps the route callers unchanged: PipelineStepRoutes.scala:30 (`addStepReporting`) and :53 (`updateStep`).
  - `LayoutWritePolicy.RestorePriorStored` is `private[services]` (LayoutPolicy.scala:16) and routes live in
    `com.helio.api`, so a route cannot name the restore value. Mirroring that makes it unreachable from any route or body.
    (`OutputConfigWritePolicy.RestorePriorStored` is NOT private, OutputConfigValidation.scala:267, so "mirroring the two"
    is only half true. Harmless.)
  - DraftDiff already carries the restore signal as `allowExplicitIds` and uses it for Outputs (DraftDiff.scala:381).
    `normalizeSteps`/`validatedConfig` (:274, :296) just need it passed in. `PipelineStep.companionFor(kind)`
    (PipelineStep.scala:333) is public, so "validateRawConfig only" can be built.
- **Other restore callers**: none missed. Every `addStep(`/`updateStep(`/`saveCore(` call site in main code is one of:
  forward apply (PatchSetApplyForward.scala:93/:99, client config that the resolvers already checked), undo
  (:106/:140/:145), rollback (:161/:259/:266), DraftRestore:47, DraftSaveService:71 (public), or a route. The reposition
  follow-ups send no config. The undo Phase-1 conflict check does not use `PipelineStepWriteChecks`. Proposal apply only
  creates new pipelines.
- **Cast claim**: true. `rawConfigProblem` (PipelineStep.scala:329-330) runs `writeConfigProblem` on every
  checkAdd/checkUpdate. Today, an undo or rollback of a stored cast with an unsupported target is refused the same way.
  Skipping `writeConfigProblem` under the restore policy fixes both.
- **Duplicate**: verified. PipelineStepWrites.scala:166-169 runs `rawConfigProblem` on the encoded stored config and
  returns 422. That is consistent with D3 and with the spec scenario.
- **Same-as-stored tolerance: a real defect, see CR1.** FilterConfig.decode (FilterStep.scala:31-44) defaults a missing
  `combinator` to `AND` and ignores every key except `combinator`/`conditions`. So the flat `{field, operator, value}`
  decodes to `FilterConfig("AND", [])`, which encodes to `{"combinator":"AND","conditions":[]}`. That is the stored text of
  every freshly added (editor-default) filter step. D3 words the tolerance as "a supplied config [that] encodes identically
  to the stored one". On the natural reading (decode the supplied config, encode it, compare), this happens:
  1. A step is stored as an empty filter.
  2. An `update_pipeline_step` arrives with the flat shape.
  3. The comparison matches, `writeConfigProblem` is skipped, and the update is silently accepted.
  That is the ticket's exact bug, on the update surface. The same applies to any extra top-level key sent alongside an
  unchanged `{combinator, conditions}`.
  The spec says "identical to the stored one", and DraftDiff's `sameConfig` (DraftDiff.scala:332-336), which D3 cites,
  compares the RAW parsed JSON. The design and the spec therefore disagree, and one of the two readings reopens AC1.

### Verdict: REFUTE

### Change Requests

1. **Pin the same-as-stored tolerance to raw JSON equality, and test the bypass.** In design D3 and task 2.3, replace
   "encodes identically" with: the supplied config's parsed JSON equals the stored config's parsed JSON (DraftDiff
   `sameConfig` semantics, no tolerant decode/re-encode before comparing).
   Add a spec scenario and a 4.6 test: a stored empty filter `{"combinator":"AND","conditions":[]}` updated with
   `{"field":"status","operator":"!=","value":"x"}` is rejected with 422. Add a mutation: switching the comparison to
   decode-then-encode turns this test red.
2. **Fix the undo scenario's outcome word.** The scenario "Undo restores a legacy invalid filter" says "the undo reports it
   as restored" for an edit or a delete. A delete undo reports `recreated` (PatchSetUndoRestorers.scala:155); only an edit
   undo reports `restored` (:108). Split the scenario, or state `restored` for edit and `recreated` for delete, so task
   4.6's assertions match the code.

### Non-blocking notes

- In D3, name the intermediate hops the policy travels through: `PipelineService.addStep`/`updateStep`,
  `PipelineStepCreate.addStepReporting` and `PipelineStepWrites.updateStep`. Give each a defaulted `ClientWrite`
  parameter, so the route call sites are not touched.
- Round-1 and round-2 notes still apply: the editor experience for a stored `neq`, the client evaluator's operator
  switch as a follow-up, and pinning that only `field`/`operator`/`value` key names are ever echoed.
