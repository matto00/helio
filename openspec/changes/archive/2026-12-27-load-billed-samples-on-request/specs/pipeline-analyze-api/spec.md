## ADDED Requirements

### Requirement: The cost verdict denies a joined billed source

The analyze response's cost verdict SHALL carry the reason `remote-fetch`, with the step's id, for every enabled join,
union or lookup step that reads a source of a kind declared `billedPerRead`.

#### Scenario: Dataset joined with BigQuery
- **WHEN** a pipeline with a dataset root and an enabled join with a BigQuery source is analyzed
- **THEN** `autoRunnable` is false and the reasons name that join step with code `remote-fetch`
