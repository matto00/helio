## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 8d6033168141bfa17d09b4e6875b48ca10e7442e (planning artifacts uncommitted in the worktree).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/validate-filter-step-configs/HEL-1766`.
- **CR1 (stored flat filter)**: resolved. The Context section now states that storage canonicalises the config and that a
  flat write became an empty filter. D3 drops the stored-flat warning, with the HEL-1235 reason, and discloses the residue.
  Task 4.3 now uses the canonical encoding. The "empty filter is not warned about" scenario pins the rule.
- **D3: proposal analyze sees the client's raw text**: verified. PipelineProposalAnalyze.scala:79 sets
  `config = req.config.compactPrint` (the request JSON, not re-encoded). Stored analyze uses the re-encoded config
  (PipelineAnalyzeReads.scala:243, PipelineAnalyzeProjection.scala:68). The claims are accurate. FilterStep does not override
  `validateRawConfig`, so the default `strictDecodeProblem` applies, and that only fails on `StepConfigTypeMismatch`
  (PipelineStep.scala:256-261). The flat shape therefore reaches the new warning and is not already rejected.
- **CR2 (description trim)**: resolved by the redesign. Descriptions keep today's per-type docs after a short prefix. No
  existing description requirement loses content, so no MODIFIED deltas are needed. write.ts:393-394 does list `groupBy`.
  D4 now uses backend kinds, and the mcp-step-type-docs delta has a "wrongly named type fails" scenario. The prefix is a list
  of about 24 kinds plus one sentence, far below any plausible limit. Deferring the limit measurement to 0.3 is acceptable
  now that nothing is removed.
- **CR4 (SingleRowShape)**: resolved in D1 and task 1.2.
- **CR5 (draft save 400)**: resolved. The requirement and the "rejected at draft save" scenario both say 400, which matches
  DraftDiff.scala:297-299 (`bad`).
- **CR3 (undo)**: **not resolved. The new text is contradicted by the code.** Evidence:
  - **Undo is not atomic today.** PatchSetUndoService.scala:24-39 (class doc): Phase 2 "stops the walk and reports every
    not-yet-reached edit `notAttempted` — edits already restored earlier in that SAME walk are never compensated back".
    `restoreAll` (:86-104) records a `Left` as `"failed"` and continues as `notAttempted`. PatchSetUndoRefusalSpec.scala:71-105
    pins this partial behaviour.
  - **A Phase-2 failure is not a 422.** PatchSetUndoRoutes.scala:31-33 maps `Right(PatchSetUndoResponse)` to `200 OK`. A
    restorer `Left` (PatchSetUndoRestorers.scala:106-110 `updateStep`, :140-141 `addStep`) becomes a per-edit `"failed"`
    inside a 200. The only whole-undo refusals are Phase-1 `ServiceError.Conflict` (409, :76-79).
  - So the design's "Undo must fail atomically (nothing partially restored)" and the spec scenario "rejected with 422 naming
    the step / no part of the undo is applied" describe behaviour that does not exist. Delivering it needs new Phase-1 work
    in `PatchSetUndoConflictCheck`, which would answer 409, not 422. Neither the design nor the tasks plan that work.
- **Unlisted restore surfaces that re-submit a stored config** (new findings):
  - **Draft-save undo**: PatchSetUndoService.scala:72-74 → DraftRestore.scala:47 `saveCore(..., DraftSaveMode.Restore)`.
    DraftDiff `normalizeSteps` (:274-292) does not consult `restoring`. A journaled `neq` config differs from the current
    stored one, so it goes through `validatedConfig` → `rawConfigProblem` → 400, and the restore fails as a whole.
    Reproduction: the owner opens a legacy `neq` filter in the editor, changes it to `!=` (or deletes the step), saves, then
    clicks Undo. After this change that undo is refused. This is the editor's main save path, and the design does not list it.
  - **Patch-set apply rollback**: PatchSetApplyRollback.scala:160-166 (`updateStep` with the prior config) and :253-266
    (`compensatePipelineStepDelete` → `addStep`). On failure it marks the edit `unrecoverable`. Reproduction: a patch set
    deletes a legacy `neq` filter step, and a later edit in the same apply fails. The rollback's `addStep` is now refused,
    so the deleted step is **permanently lost**. That is an existing pipeline changing state with no explicit decision, which
    is what AC4 forbids.
- **Precedent claim**: wrong as stated. ComputeStep's unparseable-expression check is in `validateRawConfig`
  (ComputeStep.scala:103-108). StepConfigValidation.scala:49 (analyze and the run gate) also reads `validateRawConfig`, so a
  stored unparseable compute is already analyze-invalid and run-refused. Refusing it on duplicate or undo is consistent with
  that. A legacy `neq` filter keeps analyzing and running by design (D3), so compute is not a precedent for refusing to
  restore it. The real write-only precedent is `CastStep.writeConfigProblem` (CastStep.scala:147, HEL-1436 D4). The repo's
  own stated rule for restore paths is the opposite of D3's choice:
  - PatchSetUndoRestorers.scala:175-176 (HEL-1313): "restoring stored state must never be refused".
  - DraftDiff.scala:379-380 (HEL-1733 D12): "undo restoring a journaled definition re-judges nothing it writes back, as
    patch-set rollback does", which is `OutputConfigWritePolicy.RestorePriorStored`.
- **Duplicate 422**: verified. PipelineStepWrites.scala (`duplicateStep`) runs `rawConfigProblem` on the encoded stored
  config and returns `UnprocessableEntity`. Refusing to clone a legacy invalid filter is defensible: it creates a new step
  and does not restore state.
- **D3 non-blocking**: consistent. The warning goes only into `AnalyzeSchemaWarnings`, and `StepConfigValidation`
  (`RunConfigGate`) is unchanged.

### Verdict: REFUTE

### Change Requests

1. **Fix the undo design and its spec scenario to match how undo works.** The claim "Undo must fail atomically ... 422" is
   false today (PatchSetUndoService.scala:24-39 and :86-104, PatchSetUndoRoutes.scala:31-33, PatchSetUndoRefusalSpec.scala:71-105).
   Pick one of these and make design D3, the "Undo that would restore a legacy invalid filter" scenario and task 4.6 agree:
   - (a) **Exempt restore paths**, following the repo precedent (HEL-1313, HEL-1733 D12 `RestorePriorStored`): restorers and
     rollback re-submit a stored filter config without the D2 write-only check. This needs a specified mechanism, for example
     a restore flag that bypasses `writeConfigProblem` but keeps `validateRawConfig`. Undo then keeps working, and AC4 is met
     without an escalation.
   - (b) **Keep refusal**, add a Phase-1 check in `PatchSetUndoConflictCheck` (whole-undo 409, nothing restored) and state the
     real status in the spec. This changes existing pipelines' undo, so per AC4 it needs an owner escalation; it is not a
     self-approval.
2. **Add the two missing restore surfaces to D3, with a decision, a spec scenario and a test for each:**
   - (i) **draft-save undo**: DraftRestore.scala:47 → DraftDiff `normalizeSteps`/`validatedConfig`, 400 today, whole restore
     refused. This is the editor's Undo after fixing or removing a legacy filter.
   - (ii) **patch-set apply rollback**: PatchSetApplyRollback.scala:160-166 and :253-266. A refused compensation marks the
     edit `unrecoverable`, and for a delete that permanently drops a legacy filter step. (ii) is data loss for an existing
     pipeline: under option 1(b) it must be exempted or escalated, never accepted silently.
   Update task 0.1 so the enumeration explicitly covers restore and compensation callers of `addStep`/`updateStep`/`saveCore`,
   not only client-config writes.
3. **Correct the precedent statement in D3 and the Planner Notes.** The compute check is in `validateRawConfig`, which
   analyze and runs also enforce, so it is not a precedent for refusing to restore a config that still runs. Cite
   `CastStep.writeConfigProblem` (HEL-1436 D4) as the write-only analogue, and state what cast does today on undo and rollback
   (the same latent issue). If option 1(a) is chosen, note that it also covers cast, or record it as a follow-up.

### Non-blocking notes

- A PATCH that re-sends a legacy `neq` filter's config unchanged (for example an MCP `update_pipeline_step` that only flips
  `enabled` but echoes the config) will now 422. PipelineStepWriteChecks.scala:144-156 has no same-as-stored tolerance,
  unlike DraftDiff's `sameConfig`. The spec only protects "a step update that does not supply `config`". Disclose this in
  the PR, or add the same-as-stored tolerance DraftDiff uses.
- D2 rule 1 echoes `field`/`operator`/`value` key names. These are our own vocabulary, which is acceptable under
  HEL-1924/1937, but the test in 4.1 should pin that no other key name appears.
- Round-1 notes still apply: the stored-`neq` editor experience (an error is shown, not swallowed), and the client
  evaluator's own operator switch as a follow-up.
