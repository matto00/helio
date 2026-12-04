## MODIFIED Requirements

### Requirement: MCP add_pipeline_step tool supports the stringops op
The `add_pipeline_step` MCP tool SHALL list `stringops` as a valid `op` value in its description and point at
`describe_step_type`, and `describe_step_type({type: "stringops"})` SHALL document its config shape (`operation`,
`field`, `outputColumn`, and the operation-specific `pattern`/`separator`/`index`/`fields` parameters), so
agent-driven pipeline construction can add string-cleaning steps without direct API knowledge.

#### Scenario: MCP tool schema includes stringops
- **WHEN** an MCP client inspects the `add_pipeline_step` tool's description and calls
  `describe_step_type({type: "stringops"})`
- **THEN** `stringops` appears among the step types in the description, and the lookup result documents its config
  shape
