## MODIFIED Requirements

### Requirement: MCP tool documentation matches the backend config contract
The `upsertsource` config contract an agent reads through helio-mcp SHALL be documented exactly as specified by
`pipeline-upsertsource-config`: both target forms, both modes, the identical-"not found" ownership-check behavior, and
that a cycle-forming target is rejected at write time naming the cycle. It SHALL be returned by
`describe_step_type({type: "upsertsource"})`, and the `add_pipeline_step` (and `update_pipeline_step`) description
SHALL name `upsertsource` among the step types and point at `describe_step_type` for the contract.

#### Scenario: Tool description documents both target forms and both modes
- **WHEN** an agent reads the `upsertsource` contract through `describe_step_type({type: "upsertsource"})`
- **THEN** it finds the `newSource`/`existingSource` target shapes and the `append`/`replace`
  mode values documented, matching `pipeline-upsertsource-config`

#### Scenario: Tool description documents the cycle-rejection behavior
- **WHEN** an agent reads the `upsertsource` contract through `describe_step_type({type: "upsertsource"})`
- **THEN** it finds a statement that a cycle-forming target is rejected at write time with a
  message naming the cycle, not silently accepted or generically failed

#### Scenario: Tool description documents the pipeline-owner ownership rule
- **WHEN** an agent reads the `upsertsource` contract through `describe_step_type({type: "upsertsource"})`
- **THEN** it finds a statement that an `existingSource` target must be owned by the PIPELINE
  OWNER, not the calling agent's own identity, so an agent acting on a shared/editor-granted
  pipeline is not surprised by a "not found" rejection

#### Scenario: add_pipeline_step points at the lookup
- **WHEN** an agent reads the `add_pipeline_step` tool description
- **THEN** it lists `upsertsource` among the step types and names `describe_step_type` as where its contract is
