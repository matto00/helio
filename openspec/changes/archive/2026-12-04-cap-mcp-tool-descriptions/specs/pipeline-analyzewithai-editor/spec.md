## MODIFIED Requirements

### Requirement: A persisted or agent-created step round-trips as an editable card

An `analyzewithai` step created through `add_pipeline_step` or already persisted SHALL render as a fully
editable card, not the unsupported-step notice, and a config authored through the card SHALL match the
shape `describe_step_type` documents for the op (the config `add_pipeline_step` accepts) for the same intent.

#### Scenario: An MCP-created step renders as an editable card
- **WHEN** the editor loads a pipeline containing an `analyzewithai` step created via `add_pipeline_step`
- **THEN** the card shows its input field, instruction and ordered declared schema, editable

#### Scenario: UI and agent authoring agree
- **WHEN** the same extraction intent is authored once through the card and once through
  `add_pipeline_step`
- **THEN** the two persisted configs are equal, including `outputSchema` element order
