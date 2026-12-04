## MODIFIED Requirements

### Requirement: MCP add_pipeline_step tool supports the union op
The `add_pipeline_step` MCP tool SHALL list `union` as a valid `op` value in its description and point at
`describe_step_type`, and `describe_step_type({type: "union"})` SHALL document its config shape (`secondaryInput`,
`mode` with its two supported values), so agent-driven pipeline construction can add row-stacking steps without
direct API knowledge.

#### Scenario: MCP tool schema includes union
- **WHEN** an MCP client inspects the `add_pipeline_step` tool's description and calls
  `describe_step_type({type: "union"})`
- **THEN** `union` appears among the step types in the description, and the lookup result documents its config shape
