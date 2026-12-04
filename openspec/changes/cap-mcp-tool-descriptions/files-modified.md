- `helio-mcp/src/tools/outputsDocs.ts` — new pointer constants (OUTPUT_CONFIG_POINTER_DOC, OUTPUT_CONFIG_SHORT_POINTER_DOC, ADD_OUTPUT_UPDATE_POINTER_DOC, COMPARE_POINTER_DOC, UPDATE_OUTPUT_KEYS_POINTER_DOC)
- `helio-mcp/src/tools/outputs.ts` — add_output/update_output point at their owning tools; get_output_history now carries COMPARE_CONFIG_DOC; re-exports the new constants
- `helio-mcp/src/tools/computeExpression.ts` — COMPUTE_POINTER_DOC
- `helio-mcp/src/tools/pipelineProposal.ts` — propose/analyze/apply_pipeline_proposal use the pointers
- `helio-mcp/src/tools/pipelines.ts` — create_pipeline uses the Output config pointer
- `helio-mcp/src/tools/refinement.ts` — apply_patch_set uses the Output config pointer
- `helio-mcp/src/tools/combinedProposal.ts` — apply_combined_proposal pointers, roots de-duplication, provenance drops
- `helio-mcp/src/tools/proposal.ts` — CONTROLS_COPY split into CONTROLS_RULES_COPY + CONTROLS_COMBINED_COPY (byte-identical whole), CONTROLS_POINTER_DOC
- `helio-mcp/src/tools/writePipelineSteps.ts` — add_pipeline_step points at describe_step_type instead of embedding the catalogue
- `helio-mcp/src/tools/stepTypeDocs.ts` — the now-unused STEP_CONFIG_CATALOGUE export removed (evaluation-1 CR1, cycle 2; declaration added by the orchestrator at Delivery)
- `helio-mcp/src/toolDescriptionCap.test.ts` — registry-wide description cap guard (new)
- `helio-mcp/src/toolDescriptionDestinations.test.ts` — moved blocks reachable from their destinations (new)
- `helio-mcp/src/server.descriptions.test.ts`, `helio-mcp/src/tools/stepTypeDocs.test.ts`, `helio-mcp/src/tools/computeExpressionDescription.test.ts`, `helio-mcp/src/tools/joinStepSeam.test.ts`, `helio-mcp/src/tools/insightSurface.test.ts` — assertions re-pointed to the destinations (see moved-guidance.md)
- `openspec/changes/cap-mcp-tool-descriptions/**` — tasks ticked, moved-guidance.md, evidence/

Changed tool descriptions (for HEL-1958 to rebase; `update_dashboard` untouched): add_output, add_pipeline_step, analyze_pipeline_proposal, apply_combined_proposal, apply_patch_set, apply_pipeline_proposal, create_pipeline, get_output_history (grew 1,573 to 2,240), propose_pipeline, update_output.
