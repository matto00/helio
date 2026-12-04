## MODIFIED Requirements

### Requirement: MCP add_pipeline_step tool supports the lookup op
The `add_pipeline_step` MCP tool SHALL list `lookup` as a valid `op` value in its description and point at
`describe_step_type`, and `describe_step_type({type: "lookup"})` SHALL document its config shape (`secondaryInput`,
`sourceKey`, `lookupKey`, `columns`), so agent-driven pipeline construction can add enrichment steps without direct
API knowledge.

#### Scenario: MCP tool schema includes lookup
- **WHEN** an MCP client inspects the `add_pipeline_step` tool's description and calls
  `describe_step_type({type: "lookup"})`
- **THEN** `lookup` appears among the step types in the description, and the lookup result documents its config shape
