## MODIFIED Requirements

### Requirement: MCP add_pipeline_step tool supports the datebucket op
The `add_pipeline_step` MCP tool SHALL list `datebucket` as a valid `op` value in its description and point at
`describe_step_type`, and `describe_step_type({type: "datebucket"})` SHALL document its config shape (`field`,
`granularity`, optional `outputColumn`), so agent-driven pipeline construction can add date-bucket steps without
direct API knowledge.

#### Scenario: MCP tool schema includes datebucket
- **WHEN** an MCP client inspects the `add_pipeline_step` tool's description and calls
  `describe_step_type({type: "datebucket"})`
- **THEN** `datebucket` appears among the step types in the description, and the lookup result documents its config
  shape
