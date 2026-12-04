# Moved guidance ledger (HEL-1959)

Proof: `helio-mcp/src/toolDescriptionDestinations.test.ts` (destination contains each constant verbatim; each source
carries its pointer; `describe_step_type` called through the in-memory client). Guard: `helio-mcp/src/toolDescriptionCap.test.ts`.
Lengths: `evidence/lengths-before.txt`, `evidence/lengths-after.txt`. Registry minus descriptions: identical
(`evidence/registry-diff.txt` is empty).

## Moved blocks (verbatim, constant, destination)

| Constant (file) | First ~80 characters | Removed from | Destination |
| -- | -- | -- | -- |
| each `STEP_TYPE_DOCS` entry (`stepTypeDocs.ts`; the joined `STEP_CONFIG_CATALOGUE` constant is deleted, it had no other user) | "filter → {combinator, conditions} ..." (every authorable type) | `add_pipeline_step` | `describe_step_type` result, one type per call (unchanged tool) |
| `COMPUTE_EXPRESSION_DOC` (`computeExpression.ts`) | "{column, expression, type?} — appends `column`, computed per row from `expression`." | `propose_pipeline`, `analyze_pipeline_proposal` | `describe_step_type({type: "compute"})` result |
| `OUTPUT_CONFIG_KEYS_DOC` (`outputsDocs.ts`) | "Output `config` accepts ONLY these top-level keys (anything else is rejected with a 400" | `propose_pipeline`, `create_pipeline`, `analyze_pipeline_proposal`, `apply_pipeline_proposal`, `apply_combined_proposal`, `apply_patch_set`, `update_output` | `add_output` description (stays there) |
| `COMPARE_CONFIG_DOC` | "Optional `config.compare` (HEL-1273) selects the history baseline get_output_history" | `add_output`, `update_output`, `create_pipeline`, `propose_pipeline` | `get_output_history` description |
| `CONDITIONAL_FORMATS_CONFIG_DOC` | "Optional `config.conditionalFormats` (metric, table, collection) colours values by threshold" | `add_output` | `update_output` description (stays there) |
| `INSIGHT_CONFIG_DOC` | "An `insight` Output renders a short cited narrative over other Outputs." | `add_output` | `update_output` description (stays there); `add_output` keeps the key list (inside `OUTPUT_CONFIG_KEYS_DOC`) and the creation-path clause `ADD_OUTPUT_UPDATE_POINTER_DOC` |
| `HISTORY_PAYLOADS_CONFIG_DOC` | "Optional `config.historyPayloads` (boolean, off by default) opts this Output" | not moved | stays in `update_output` |
| `CONTROLS_RULES_COPY` (`proposal.ts`, the first part of the old `CONTROLS_COPY`) | "An output panel may declare `controls: [{ kind: date-range\|dropdown\|numeric-range\|text," | `apply_combined_proposal` | `apply_proposal` description (already verbatim there); `CONTROLS_COPY` is now `CONTROLS_RULES_COPY + CONTROLS_COMBINED_COPY`, byte-identical for `apply_proposal`, `propose_dashboard`, `replace_dashboard_contents` |

`CONTROLS_COMBINED_COPY` ("With apply_combined_proposal, a panel bound to the "$pipelineOutput" sentinel ...") stays in `apply_combined_proposal`.

## Pointers added (constant, text lives in `outputsDocs.ts` unless noted)

- `OUTPUT_CONFIG_POINTER_DOC`: `create_pipeline`, `propose_pipeline`, `analyze_pipeline_proposal`, `apply_pipeline_proposal`, `apply_patch_set` (names add_output, get_output_history, update_output; keeps "rejected with a 400").
- `OUTPUT_CONFIG_SHORT_POINTER_DOC`: `apply_combined_proposal` (the design's 114-character pointer, verbatim).
- `COMPARE_POINTER_DOC`: `add_output`, `update_output` (names get_output_history; scopes "any other value is rejected by the backend with a 400" to compare values and keeps "this tool does not validate it"). `get_output_history` now opens the verbatim `COMPARE_CONFIG_DOC` with the lead-in "An Output's `config.compare` (set with add_output/update_output): ".
- `UPDATE_OUTPUT_KEYS_POINTER_DOC` also names chart styling, heatmap/histogram and reference lines/bands as living in add_output's description.
- `ADD_OUTPUT_UPDATE_POINTER_DOC`: `add_output` (names update_output; keeps "Creating an insight does not render it ... or refresh_insight").
- `UPDATE_OUTPUT_KEYS_POINTER_DOC`: `update_output` (names add_output and chart `annotation`; keeps "A key already stored on an Output may be re-sent unchanged.").
- `COMPUTE_POINTER_DOC` (`computeExpression.ts`): `propose_pipeline`, `analyze_pipeline_proposal`.
- `CONTROLS_POINTER_DOC` (`proposal.ts`): `apply_combined_proposal` ("Panel `controls` rules: see apply_proposal's description.").
- `add_pipeline_step`: inline sentence "call describe_step_type({type}) for that type's full contract (keys, allowed values, example)."; `STEP_TYPES_PREFIX` still first.

## De-duplicated, not moved verbatim (`apply_combined_proposal`)

The "Each `pipeline.roots[]` element is EITHER ..." paragraph was replaced by "`pipeline.roots[]` (non-empty) and `pipeline.steps` take the shapes in propose_pipeline's description (an inline `csv` root is rejected at apply, see apply_pipeline_proposal)." The equivalent guidance stays in `propose_pipeline` ("each root is EITHER an existing caller-owned `sourceId` OR an inline new-source spec", "may be empty to bind the raw source schema unchanged") and `apply_pipeline_proposal` ("An inline `csv` source is REJECTED at this apply step"); the destinations test asserts each fragment.

## Provenance drops (not guidance)

- `apply_combined_proposal`: the parenthetical "(evaluator-final round 2: the real contract has TWO accepted slots, not one, but only ONE that produces a real binding — read from CombinedProposalService's flatIsBlessed/configIsBlessed directly, not guessed)", the ticket id "(HEL-387)", and the sentence "`pipeline.roots` is a non-empty array (HEL-914) instead of the old singular `pipeline.source`." (the non-empty rule is kept in the roots pointer). The three sentinel bullets that carry the actual rule are kept.
- `add_pipeline_step`: the lead-in "(the per-type contracts follow; describe_step_type returns any one of them on its own)" is replaced by the pointer sentence.

## Re-pointed assertions (never deleted or loosened)

| File | Test (new title) | Old tool | New tool |
| -- | -- | -- | -- |
| `src/server.descriptions.test.ts` | "add_output documents the Output config key set and aggregation shapes" (all 12 key/shape strings kept) | add_output, update_output, create_pipeline, propose_pipeline, analyze_pipeline_proposal, apply_pipeline_proposal, apply_combined_proposal, apply_patch_set | add_output (full assertion); the other seven get "points at add_output ..." (names `add_output's description`, keeps literal "rejected with a 400", not "merges one level deep") |
| `src/server.descriptions.test.ts` | "update_output documents the conditionalFormats rule shape" (all 15 words kept) | add_output, update_output | update_output; add_output asserts the key `conditionalFormats` in its key list (existing key-set test) and names update_output (`insightSurface`/destinations test) |
| `src/server.descriptions.test.ts` | "propose_dashboard/apply_proposal/replace_dashboard_contents document controls and the apply-time 400" ("controls: [{ kind:" kept) | + apply_combined_proposal | apply_combined_proposal now asserts the pointer "Panel `controls` rules: see apply_proposal's description.", "HTTP 400" and "the pipeline is rolled back"; apply_proposal keeps its own literal case |
| `src/server.descriptions.test.ts` | "documents compare on add_output, update_output, create_pipeline, propose_pipeline only" | the four write tools hold "previous_run" | `get_output_history` holds "compare" and "previous_run"; the four write tools hold "compare" and name get_output_history; place_outputs still has none |
| `src/tools/stepTypeDocs.test.ts` | "describe_step_type returns every per-type doc verbatim ..." (was "still carries every per-type doc behind the prefix in add_pipeline_step") | add_pipeline_step | describe_step_type via its handler; plus "add_pipeline_step points at describe_step_type for the per-type contracts" |
| `src/tools/computeExpressionDescription.test.ts` | "is returned by describe_step_type for compute, and add_pipeline_step, propose_pipeline and analyze_pipeline_proposal point at it" | add_pipeline_step, propose_pipeline, analyze_pipeline_proposal | describe_step_type("compute") contains `COMPUTE_EXPRESSION_DOC`; the three tools carry the pointer |
| `src/tools/joinStepSeam.test.ts` | the three join-shape tests unchanged; the shape is now parsed from `describeStepType("join")` | add_pipeline_step | describe_step_type; new test "add_pipeline_step points at describe_step_type for the join contract" |
| `src/tools/insightSurface.test.ts` | "update_output documents the stored-ids rule and that creation does not render" (STORED ids sentence) | add_output, update_output | update_output; "add_output lists the insight keys, says creation does not render, and points at update_output" |
| `src/tools/insightSurface.test.ts` | "the keys doc lists the insight keys" | create_pipeline | add_output (the key list); create_pipeline names `add_output's description` |
| `src/tools/runCapSeam.test.ts` | unchanged and green for both apply tools (rows-preview sentence kept in `apply_combined_proposal`) | | |

`mcp-panel-composition-tools` (`update_output` names chart `annotation`) is kept by `UPDATE_OUTPUT_KEYS_POINTER_DOC`.
