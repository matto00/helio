## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 7856c18dc08e7f5d24d40a41f33d7b96ba38f630. The planning artifacts are untracked in the change dir.
Scratch scripts and outputs for this round are in `/home/matt/Development/helio/.concertino/scratch/HEL-1959/sk2-*`.

### What I verified (with evidence)

- **Premise, re-measured from the live registry.**
  - `sk2-measure.mts` calls `listRegisteredTools()` and finds 81 tools.
  - The same eight tools are over the cap, at the ticket's exact sizes: 25427, 8176, 6908, 6747, 6347, 6277, 6054
    and 5510.
  - The next largest is apply_pipeline_proposal at 4075.
- **Client limit and unit.** `.concertino/runs/HEL-1766/evidence/description-limit.md` quotes the 2.1.333 bundle:
  `r.description.length <= Jle()`, `Q3r=4096`, `Z3r=16384`. D1's unit, UTF-16 `.length`, is correct. The extra
  UTF-8 byte bound is a sound hedge.
- **Constant sizes and where each appears** (`sk2-consts.mts`):
  - Sizes: KEYS 2248, COMPARE 666, CF 1014, INSIGHT 1061, HISTPAY 898, COMPUTE 2568, CATALOGUE 23318, movable
    CONTROLS 568.
  - KEYS is in exactly eight tools, which matches the corrected Context.
  - The constant-to-tool map matches D2's "Removed from" column.
- **The destinations and other sources fit**, projected from the measured constants:
  - add_output about 3.5k
  - update_output about 3.6k
  - get_output_history about 2.2k
  - propose_pipeline about 3.0k
  - create_pipeline about 3.7k
  - apply_patch_set about 3.3k
  - analyze_pipeline_proposal about 2.0k
  - apply_pipeline_proposal about 1.9k
  - add_pipeline_step about 2.2k
- **Round-1 CR2 is resolved.** The rows sentence stays in apply_combined_proposal, so `runCapSeam.test.ts` and
  `pipeline-run-response-preview` stay intact.
- **Round-1 CR3 is partly resolved.** Deltas for union, stringops, lookup, assert and upsertsource are drafted. Their
  headers match the base specs exactly (`grep -Fx`).
- **Round-1 CR4 and CR5 are resolved.** `openspec validate cap-mcp-tool-descriptions --type change --strict` prints
  "valid".
- **`get_output_history` keeps its "previous run" ban.** The test is `server.descriptions.test.ts:198` (lowercase
  `not.toContain("previous run")`), and COMPARE_CONFIG_DOC does not contain that phrase.
- **The guard plan (D3) is non-vacuous.**
  - It enumerates the live registry and has a ≥81 floor plus named tools.
  - Mutations (a), (b) and (c) cover two modules and a new tool.
  - The describe_step_type test takes its types from the backend fixture, not from `STEP_TYPE_DOCS`' keys.
- **apply_combined_proposal budget, measured** (`sk2-combined.mts`, the design's exact removals applied to the live
  6,908-character description):
  - Removals: KEYS plus newline (2249), the movable controls (568), the roots paragraph (308), and the narrow
    provenance strings the "about 181" figure counts.
    - Result: **3602**.
  - The design's example pointers are 100, 57 and **203** characters. The roots example is over its own "at most 170".
    - With those examples: **3965**.
    - At the stated maxima (110/70/170): **3955**.
  - Dropping the whole "(evaluator-final round 2: … not guessed)" parenthetical (210) instead of only its provenance
    strings gives 3507 → 3870 with the example pointers.
- **The `sentinel` rule lives in only one place.** "exactly one is required if any dashboard panel uses the sentinel"
  appears only in apply_combined_proposal. It sits inside the "Returns { pipeline, dashboard } …" sentence (336
  characters). apply_proposal, propose_dashboard and replace_dashboard_contents mention the sentinel only in the
  controls sentence.
- **The `steps` clause has a destination.** "`pipeline.steps` may be empty to bind the raw source schema unchanged",
  inside the roots paragraph, is in propose_pipeline as "— may be empty to bind the raw source schema unchanged.".
  D2 does not name it.
- **Existing assertions the trim touches:**
  - `server.descriptions.test.ts:99-131`: the key list plus the literal "rejected with a 400", on all eight tools.
  - `server.descriptions.test.ts:201-209`: `compare` plus `previous_run` on four tools.
  - `insightSurface.test.ts:126-157`: the insight docs in add_output and update_output, and "insight: `preset`" in
    create_pipeline.
  - `stepTypeDocs.test.ts:169-174`.
  - `computeExpressionDescription.test.ts:65-70`.
  - `joinStepSeam.test.ts`, which parses the join shape out of add_pipeline_step's description.
- **The remaining spec grep** covered every `openspec/specs/**/spec.md` that mentions a trimmed tool. Gaps are listed
  in CR3.

### Verdict: REFUTE

The design is close. Three gaps remain, and each would let the executor follow the plan to the letter and still break
C2, C4 or the 3,950 target.

### Change Requests

1. **apply_combined_proposal's budget is still wrong when measured (the open part of round-1 CR1).**
   - **The 3,950 target is missed.** design.md says the plan gives about 3,955 at the pointer maxima and about 3,900
     with the example wording. Measured, it is 3,955 and **3,965**: both over 3,950. The example roots pointer is 203
     characters, not "at most 170".
   - **The fallback lever can delete guidance.** The only extra lever named moves the "Returns …" clauses to a
     pointer. That would delete "exactly one is required if any dashboard panel uses the sentinel", a rule that exists
     in no other description. That breaks C2 and AC2.
   - **The pointer wording fails an existing test.** The example known-keys pointer ("unknown keys are a 400") fails
     the existing literal `toContain("rejected with a 400")` in `server.descriptions.test.ts:128`. C4 forbids
     loosening that assertion.
   - **Required revisions to design.md:**
     - **(a) Provenance.** Say exactly which text is dropped as provenance. Recommended: the whole parenthetical
       "(evaluator-final round 2: … not guessed)". Its non-provenance half, "the real contract has TWO accepted slots
       …", only summarises the three bullets that follow. That drop measures 3,870 with the example pointers.
     - **(b) Pointer examples.** Make each pointer example fit its stated maximum.
     - **(c) Known-keys pointer.** It must contain the literal "rejected with a 400".
     - **(d) Projection.** Restate the projection from the corrected numbers.
     - **(e) Fallback lever.** It must keep the sentinel-count rule verbatim in apply_combined_proposal.

2. **The roots paragraph has no verbatim destination, and no test covers it.**
   - D2's table calls that destination "verbatim", but the moved 308-character paragraph is not verbatim anywhere.
   - D4's mechanism (a shared exported constant found in the destination) does not apply to it.
   - Required revision: in D2 and D4, name the exact destination fragments and require
     `toolDescriptionDestinations.test.ts` to assert each one in its tool through the tool list:
     - propose_pipeline's "each root is EITHER an existing caller-owned `sourceId` OR an inline new-source spec"
     - propose_pipeline's "may be empty to bind the raw source schema unchanged"
     - apply_pipeline_proposal's "An inline `csv` source is REJECTED at this apply step"

     The ledger must record this as de-duplication of equivalent guidance, not a verbatim move.

3. **The spec-delta list is still incomplete.** Draft these, or name each in D6 with its disposition:
   - `pipeline-date-bucket-op`, "MCP add_pipeline_step tool supports the datebucket op". It requires
     add_pipeline_step to "document its config shape (`field`, `granularity`, optional `outputColumn`)", which the
     catalogue move takes away. This is the same class as union, stringops and lookup.
   - `pipeline-analyzewithai-editor`, `pipeline-convertformat-editor` and `pipeline-generatetext-editor`, "A persisted
     or agent-created step round-trips as an editable card". Each says "the shape documented for the op by
     `add_pipeline_step`". After the move that shape is documented by `describe_step_type`. Either modify these, or
     state in D6 why the wording still holds (add_pipeline_step's PREFIX points at it).

### Non-blocking notes

- design.md Context gives COMPUTE_EXPRESSION_DOC as "about 2,850". Measured, it is 2,568.
- COMPARE_CONFIG_DOC moved verbatim into get_output_history reads "…for this Output…; this tool does not validate
  it". That is slightly odd in a read tool that takes no config, but accurate enough. Rewording would break
  verbatim-ness, so leave it.
- "Creating an insight does not render it immediately" is creation-path guidance. Moving it out of add_output leaves
  that fact only in update_output. Consider keeping a one-clause mention in add_output's insight pointer.
- Task 4.4 should name `joinStepSeam.test.ts` explicitly; it parses the join shape out of add_pipeline_step's
  description. It should also name the two `server.descriptions.test.ts` it.each blocks and the
  `insightSurface.test.ts` blocks above, so none is missed or silently loosened.
