## ADDED Requirements

### Requirement: The system prompt tells the model to name objects in replies
`AssistantSystemPrompt` SHALL instruct the model that, in text replies to the user, it refers to dashboards,
pipelines, Outputs, panels and data sources by their names and never by their ids (ids stay in tool calls only).

#### Scenario: The prompt carries the refer-by-name rule
- **WHEN** the system prompt text is built
- **THEN** it contains the rule to refer to objects by name, never by id, in replies to the user
