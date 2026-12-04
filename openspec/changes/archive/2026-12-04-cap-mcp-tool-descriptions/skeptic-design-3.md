## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 7856c18dc08e7f5d24d40a41f33d7b96ba38f630. The planning artifacts are untracked in the change dir.
Scratch scripts and outputs for this round are in `/home/matt/Development/helio/.concertino/scratch/HEL-1959/sk3-*`:
`sk3-measure.mts`, `sk3-descs.json`, `sk3-combined.mts`, `sk3-combined-final.txt` and `sk3-proj.mts`.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/trim-mcp-tool-descriptions/HEL-1959`.
- **Premise, re-measured from the live registry.** `sk3-measure.mts` calls `listRegisteredTools()`:
  - It finds 81 tools, none with an empty description.
  - Over the cap, in characters (UTF-8 bytes in brackets):
    - add_pipeline_step 25427 (25621)
    - propose_pipeline 8176 (8200)
    - apply_combined_proposal 6908 (6928)
    - analyze_pipeline_proposal 6747 (6761)
    - create_pipeline 6347 (6363)
    - update_output 6277 (6283)
    - add_output 6054 (6060)
    - apply_patch_set 5510 (5518)
  - The next largest is apply_pipeline_proposal at 4075 (4081 bytes), so no other tool fails the byte bound either. D1's claim holds.
- **Client limit and unit.** `.concertino/runs/HEL-1766/evidence/description-limit.md` quotes `r.description.length <= Jle()`, `Q3r=4096`, `Z3r=16384`. The unit is UTF-16 `.length`, as D1 says.
- **apply_combined_proposal budget, applied exactly as design.md states** (`sk3-combined.mts`):
  - Start: 6908.
  - Removals, each found exactly once:
    - KEYS plus newline, -2249
    - the movable controls sentences, -568 (`CONTROLS_COPY` up to "With apply_combined_proposal")
    - the roots paragraph, -308
    - the "(HEL-914) … `pipeline.source`." sentence, -95
    - the whole "(evaluator-final round 2: … not guessed)" parenthetical, -210
    - " (HEL-387)", -10
  - Base: **3468**. The design says 3,507, so it is conservative.
  - The pointers measure 114, 57 and 175, exactly as stated.
  - Final: **3817** characters (3835 bytes), under both 3,950 and 4096.
  - Every kept item is still present: the sentinel-count rule, the rows sentence, the combined-only controls sentence, the literal "rejected with a 400", the insight `reads.outputs` sentence, the step-types prefix, the sentinel bullets, the form sentence and the pre-existing-Output sentence.
  - Round-2 CR1 (a) through (e) are resolved.
- **Every other changed description, projected from the measured constants** (D2 removals plus a 267-character generic pointer):
  - add_pipeline_step 2109
  - propose_pipeline 2961
  - analyze_pipeline_proposal 2198
  - create_pipeline 3700
  - apply_pipeline_proposal 2094
  - apply_patch_set 3529
  - add_output 3580
  - update_output 3630
  - get_output_history 2239 (it gains COMPARE)
  - All are under 3,950.
- **Constant locations match D2's "Removed from" column.** Sizes and the tools that carry each constant:
  - KEYS (2248): 8 tools.
  - COMPARE (666): add_output, update_output, create_pipeline and propose_pipeline.
  - CF (1014) and INSIGHT (1061): add_output and update_output.
  - HISTPAY (898): update_output.
  - CATALOGUE (23318): add_pipeline_step only.
  - `COMPUTE_EXPRESSION_DOC` (2568) is in `STEP_TYPE_DOCS.compute` (`stepTypeDocs.ts:76`, `"compute → " + COMPUTE_EXPRESSION_DOC`).
  - `describe_step_type` returns `STEP_TYPE_DOCS[type]` verbatim (`stepTypeDocs.ts:298-312`).
- **Every moved paragraph is reachable from a destination that exists now:**
  - KEYS stays in add_output, including "A key already stored on an Output may be re-sent unchanged."
  - CF, INSIGHT and HISTPAY stay in update_output.
  - The movable controls text is verbatim in apply_proposal (and also in propose_dashboard and replace_dashboard_contents).
  - The three roots fragments sit in the tools D2 names:
    - propose_pipeline has "each root is EITHER …" and "may be empty to bind …".
    - apply_pipeline_proposal has "An inline `csv` source is REJECTED at this apply step".
  - Round-2 CR2 is resolved.
- **Spec deltas.**
  - `openspec validate cap-mcp-tool-descriptions --type change --strict` prints "Change 'cap-mcp-tool-descriptions' is valid".
  - Every MODIFIED header matches its base spec exactly.
  - A script comparing scenario titles finds that no base scenario is dropped from any of the 13 modified requirements.
  - The datebucket, analyzewithai, convertformat and generatetext deltas now exist, so round-2 CR3 is resolved.
- **The other specs that mention a trimmed tool's description need no delta:**
  - assistant-insight-proposals: the backend assistant's own `propose_pipeline` (`AssistantToolExecutor.scala`), not MCP.
  - mcp-pipeline-proposal-tools: the dry-run text is not in a moved block. I measured that "dry run", "live fetch" and "429" survive in propose_pipeline.
  - pipeline-analyze-schema-warnings, mcp-patch-set-tools and mcp-pipeline-step-placement: their text is not in a moved block.
  - mcp-step-type-docs: per-type docs "MAY follow" the prefix.
  - mcp-panel-composition-tools: covered by the `annotation` keep-rule. `annotation` appears in update_output only inside KEYS, so the keep-rule is necessary and correct.
  - mcp-output-tools get_output_history: COMPARE has `previous_run`, not "previous run", so `server.descriptions.test.ts:198` stays green.
- **Guard and destinations plan (D3, D4) is non-vacuous.**
  - The guard enumerates the live registry and has a ≥81 floor.
  - The named tools `describe_step_type`, `add_output` and `move_panels` all exist.
  - Mutations (a), (b) and (c) span two modules and a new tool. Mutation (d) breaks the destinations test.
  - The `describe_step_type` proof takes its types from the backend fixture, not from `STEP_TYPE_DOCS`' keys.
- **Existing description tests that break.** I measured which assertions fail once the plan is applied:
  - `server.descriptions.test.ts:100-131`: key list and "rejected with a 400" on 8 tools.
  - `server.descriptions.test.ts:134-160`: conditionalFormats in add_output.
  - `server.descriptions.test.ts:200-208`: `previous_run` on 4 tools.
  - `insightSurface.test.ts:126-157`: STORED ids in add_output; "insight: `preset`" in create_pipeline.
  - `stepTypeDocs.test.ts:169`.
  - `computeExpressionDescription.test.ts`.
  - `joinStepSeam.test.ts`, which slices "join → {" to "assert → {".
  - `server.descriptions.test.ts:162-173`: "controls: [{ kind:" in apply_combined_proposal.

  Every one of these has its expectation present at the destination, so D4's "re-point, same expectation, new tool" rule
  covers it without loosening. `runCapSeam.test.ts`, `proposePipelineDescription.test.ts`,
  `chartTypeDescriptions.test.ts` (place_outputs and update_panel_appearance) and `insightSurface.reads.test.ts` are
  unaffected.

### Verdict: CONFIRM

The design is sound enough to implement. Every budget is measured with margin. Every moved block has an existing
verbatim destination, and the two non-verbatim cases (roots, controls) have named, tested fragments. The spec deltas
are complete and valid. The guard is registry-wide and has mutations that can make it fail.

### Non-blocking notes

- **Name the controls test in task 4.4.** It does not list `server.descriptions.test.ts:162-173`: "controls: [{ kind:"
  on apply_combined_proposal fails once the movable sentences go, because the 57-character pointer lacks that literal.
  - Re-pointing it means that case now asserts the pointer names apply_proposal, while apply_proposal's own case
    keeps the literal.
  - Record it in the re-pointed list so it is not read as a dropped case.
  - The same applies to the add_output case of the "STORED ids" assertion in `insightSurface.test.ts:126-136`. Its
    destination is update_output, which already has its own case.
- **The D2 pointer example conflicts with task 4.4 and the spec delta.** The generic source-pointer example ("Unknown
  keys are a 400") lacks the literal "rejected with a 400" that task 4.4 says to keep. The `mcp-output-tools` delta
  ("state that unknown keys are rejected with a 400") requires it too. Follow the task and the spec: each pointer must
  contain "rejected with a 400".
- **Correct the KEYS count in the proposal.** proposal.md's Why says the Output config contract is "pasted into nine
  tools"; it is measured in eight, which design.md's Context already states correctly.
- **Expect a smaller base.** design.md's apply_combined_proposal base (3,507) is 39 characters more than measured
  (3,468), so the real result should land near 3,817, not 3,856.
