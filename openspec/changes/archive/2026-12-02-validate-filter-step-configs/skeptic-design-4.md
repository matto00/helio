## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 8d6033168141bfa17d09b4e6875b48ca10e7442e (planning artifacts uncommitted in the worktree).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/validate-filter-step-configs/HEL-1766`.
- **r3 CR1 (same-as-stored tolerance) is resolved in all three artifacts, and they agree.**
  - design D3 now says "PARSED RAW JSON equals the stored config's parsed JSON (DraftDiff `sameConfig` semantics,
    DraftDiff.scala:332; never a tolerant decode/re-encode before comparing...)" and gives the reason (flat decodes to
    the stored empty filter).
  - The spec says "identical to the stored one (compared without normalising either side)". A new scenario, "A flat
    config sent to update an empty filter is rejected", requires 422 with the stored config unchanged.
  - Task 2.3 says "parsed raw JSON equality (no decode/re-encode)". Task 4.6 lists "flat over empty 422" and the
    "decode-then-encode compare" mutation.
  - Ground truth: `DraftDiff.sameConfig` (DraftDiff.scala:332-336) is `parseJson` equality, so the cited semantics are
    real. spray `JsObject` equality is map-based, so key order does not matter and a genuine echo still matches.
  - Feasibility: `PipelineStepWriteChecks.checkUpdateConfig` (PipelineStepWriteChecks.scala:155-156) has both
    `existing.config` (the stored text) and `cfgJson`, so the comparison can be made right before the `rawConfigProblem`
    call. Under raw equality, flat `{field,operator,value}` is not equal to `{"combinator":"AND","conditions":[]}`, so
    `writeConfigProblem` runs and returns 422. The scenario is reachable as written.
  - The draft-save path is consistent too. DraftDiff.scala:284-292 checks raw `sameConfig` first and only then runs
    `validatedConfig`, so a flat draft over a stored empty filter is validated and rejected with 400.
- **r3 CR2 (undo outcome word) is resolved.** The scenario now says `restored` for an edit and `recreated` for a delete.
  Ground truth: PatchSetUndoRestorers.scala:108 (`"restored"`, step edit) and :155 (`"recreated"`, step delete). Task 4.6
  asserts "undo edit (`restored`), undo delete (`recreated`)".
- **r3 non-blocking note taken up.** D3 now names the hops: `PipelineService.addStep`/`updateStep`
  (PipelineService.scala:260, :263, :266), then `addStepReporting`/`PipelineStepWrites.updateStep`, then
  `checkAdd`/`checkUpdate`. Each gets a defaulted `ClientWrite` parameter. The `LayoutWritePolicy`-only privacy model
  corrects round 3's half-true "mirroring the two".
- **No new contradictions found.**
  - D2's status list (422 everywhere, 400 for draft save) matches the spec requirement text and its scenarios.
  - D3's restore exemptions (undo :106/:140, rollback :160-166/:253-266, DraftRestore:47) match the spec scenarios and
    tasks 2.2 and 4.6.
  - Duplicate refusal matches D3, the spec scenario and task 4.6.
  - The analyze-warning spec matches D3: stored and proposal, non-blocking, silent on empty filters.
  - The MCP spec matches D4 and tasks 5.1 and 6.x.
  - Every ticket AC (1-7) still maps to tasks: AC1 to 2.x/4.2/4.6, analyze to 3.1/4.3, AC2 to 0.3/6.x/5.1, AC3 to 1.x,
    AC4 to D3/4.3/4.6, AC5 to 5.2, AC6 to 0.2/4.5, AC7 to D5 and the Planner Notes.

### Verdict: CONFIRM

### Non-blocking notes

- tasks.md lists 4.6 before 4.4/4.5. This is cosmetic, but keep the IDs stable when citing evidence.
- Pin in a test that the same-as-stored skip bypasses only `writeConfigProblem`, so `validateRawConfig` still runs on an
  echoed config (D3 implies this; the spec does not say it).
- The round 1-3 notes still apply: the editor experience for a stored `neq`, the client evaluator's operator switch as
  a follow-up, and only the `field`/`operator`/`value` key names are ever echoed.
