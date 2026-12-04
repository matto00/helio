## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 7856c18dc08e7f5d24d40a41f33d7b96ba38f630. The planning artifacts are untracked in the change dir.
Scratch scripts and outputs are in `/home/matt/Development/helio/.concertino/scratch/HEL-1959/skeptic-*`.

### What I verified (with evidence)

- **Premise re-measured from the live registry.** `skeptic-measure.mts` calls `listRegisteredTools()` (the
  in-memory MCP client list) and finds 81 tools. The same eight are over 4096: add_pipeline_step 25427,
  propose_pipeline 8176, apply_combined_proposal 6908, analyze_pipeline_proposal 6747, create_pipeline 6347,
  update_output 6277, add_output 6054, apply_patch_set 5510. The next is apply_pipeline_proposal at 4075. This
  matches the ticket and the design.
- **Client limit and unit.** `.concertino/runs/HEL-1766/evidence/description-limit.md` quotes the 2.1.333 bundle:
  `r.description.length <= Jle()`, with `Q3r=4096` and `Z3r=16384` for deferred tools. D1's UTF-16 unit is correct,
  and the extra UTF-8 byte bound is a sound hedge. Before the trim, bytes exceed characters only on the same eight
  tools.
- **Registry completeness.** `createServer` (`src/server.ts:63-78`) registers every module unconditionally, so
  `listRegisteredTools()` sees every tool and the D3 guard covers every tool.
- **Constant sizes and where each appears** (`skeptic-consts.mts`):
  - Sizes: COMPARE 666, KEYS 2248 (FORMAT_VOCAB 372 included), CF 1014, INSIGHT 1061, HISTPAY 898, INS_READS 253,
    COMPUTE 2568, CATALOGUE 23318, PREFIX 418, CONTROLS_COPY 768.
  - KEYS appears verbatim in exactly 8 tools, not "nine" as design Context says. COMPARE appears in 4, as claimed.
    apply_proposal contains CONTROLS_COPY verbatim. apply_pipeline_proposal contains the rows-preview sentence
    verbatim.
- **describe_step_type reachability.** `describeStepType` returns `STEP_TYPE_DOCS[type]` verbatim
  (`stepTypeDocs.ts:296-312`). `STEP_CONFIG_CATALOGUE` is `Object.values(STEP_TYPE_DOCS).join("; ")`, and
  `compute` is `"compute → " + COMPUTE_EXPRESSION_DOC`. So both the catalogue and the grammar can be reached through
  the tool.
- **D2 fit, projected with the design's own example pointer (267 characters):**
  - add_pipeline_step: about 2.2k
  - propose_pipeline: about 3.0k
  - analyze_pipeline_proposal: about 2.3k
  - create_pipeline: about 3.7k
  - update_output: about 3.7k
  - add_output: about 3.5k
  - apply_patch_set: about 3.5k
  - apply_pipeline_proposal: about 2.1k
  - get_output_history (destination): about 2.2k
  - **apply_combined_proposal does NOT fit** (`skeptic-combined.mts`). Removing KEYS, the movable part of
    CONTROLS_COPY (568; the combined-only sentence is 200) and the rows sentence (210) leaves 3882. With the design's
    pointers that is 4282, or 4101 after every provenance drop the design names (181 characters). Both are over 4096
    and over the 3,950 target.
- **Spec requirements that read a trimmed description**, grepped across every `openspec/specs/**/spec.md` and read in
  full where relevant. Gaps are in the Change Requests below.
- **Delta headers.** All 5 MODIFIED headers match their base specs exactly (`grep -Fx`).
- **Existing tests that will be affected:**
  - `runCapSeam.test.ts:73-81` (`it.each` over apply_pipeline_proposal and apply_combined_proposal: "at most 10",
    "rowsTruncated", "get_output_rows")
  - `computeExpressionDescription.test.ts:65-70` (COMPUTE in add_pipeline_step, propose_pipeline and
    analyze_pipeline_proposal)
  - `durationFormatSeam.test.ts` (on the constant only, so not affected)
- **get_output_history "previous run" ban** (mcp-output-tools). COMPARE_CONFIG_DOC contains "previous_run" and
  "previous recorded run" but not the phrase "previous run". Moving it there keeps that requirement satisfied.

### Verdict: REFUTE

### Change Requests

1. **D2 does not fit apply_combined_proposal. Budget it explicitly.**
   - Measured: with D2 and the design's example pointer, apply_combined_proposal is 4,282 characters, or 4,101 after
     every named provenance drop. That is over the cap, not just over the 3,950 target.
   - D2's only escape hatch covers a *destination* overflowing, not a *source*.
   - Required revision: name the additional moves for apply_combined_proposal and give a measured projection
     ≤ 3,950 in design.md. For example:
     - a short KEYS pointer (about 90 characters, still satisfying the "unknown keys are a 400; names add_output"
       scenario);
     - moving the `pipeline.roots[]` paragraph to apply_pipeline_proposal;
     - or dropping the form-panel sentence if apply_proposal already covers it.
   - Each move must name its verbatim destination.
   - CR2 changes this arithmetic, so settle CR2 first.

2. **The rows-preview move breaks an existing requirement and a test, and no delta covers it.**
   - `openspec/specs/pipeline-run-response-preview/spec.md`, "The MCP apply tools pass the capped run through and say
     so", requires *each* of apply_pipeline_proposal and apply_combined_proposal's descriptions to state the 10-row
     preview, `rowCount`, `rowsTruncated` and `get_output_rows`.
   - `runCapSeam.test.ts:73-81` asserts this for both tools.
   - D2 moves the sentence out of apply_combined_proposal. Re-pointing that `it.each` to a single tool loosens it,
     which contradicts C4.
   - Required revision, one of:
     - (a) keep the sentence (210 characters) in apply_combined_proposal and fund it under CR1; or
     - (b) add a MODIFIED delta for that requirement, and state explicitly in design.md that C4 is deliberately
       relaxed for this one assertion, with the reason.

3. **The spec-delta list is incomplete.** Add each of these to D6's "known" list and to task 2.1, preferably
   drafted now:
   - `pipeline-union-op` "MCP add_pipeline_step tool supports the union op"
   - `pipeline-string-ops-op` "MCP add_pipeline_step tool supports the stringops op"
   - `pipeline-lookup-op` "MCP add_pipeline_step tool supports the lookup op"
   - `mcp-assert-step-authoring` "add_pipeline_step documents and Zod-validates the assert op"

   Each of these four requires the op's config shape to be documented in add_pipeline_step's description. The
   catalogue move takes that away, so each needs a delta pointing at `describe_step_type`.

   - `mcp-panel-composition-tools` "Image panel caption and chart Output annotation are set through their own MCP
     tools": update_output's description must document `annotation`. Its only mention today is inside KEYS
     (verified: the single occurrence of `annotation` in update_output is in the KEYS key list), which D2 removes
     from update_output. This needs either a delta (update_output points at add_output) or a retained mention.
   - `pipeline-run-response-preview`, per CR2 (b).

4. **The drafted conditionalFormats delta scenario is malformed.**
   - In `specs/mcp-output-tools/spec.md`, the scenario "add_output documents the rule shape" stacks two WHEN/THEN
     pairs.
   - It says add_output names update_output twice.
   - Its title contradicts the new requirement, since add_output no longer documents the rule shape.
   - Required revision: split it into two scenarios with accurate titles: "update_output documents the rule shape"
     and "add_output points at update_output".

5. **Fix the miscount in design.md Context.** "Nine tools (...)" lists eight, and KEYS is measured in exactly 8
   descriptions.

### Non-blocking notes

- D4's describe_step_type test: iterate the authorable list from
  `shared-test-fixtures/pipeline-steps/step-type-contract.json`, not `Object.keys(STEP_TYPE_DOCS)`. Iterating the
  keys is tautological with the lookup's own table.
- KEYS ends with "A key already stored on an Output may be re-sent unchanged." That is an update-path rule, and it
  ends up only in add_output. Consider stating it in update_output's pointer.
- D3's non-empty-list assertion is a weak floor. A minimum count, for example ≥ 81 at authoring time, or an assertion
  that a known tool such as describe_step_type is present, would catch a silently unregistered module.
- Keep the get_output_history "previous run" test green after COMPARE moves there. It passes today on the constant's
  text.
