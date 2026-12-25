## ADDED Requirements

### Requirement: A deleted pipeline's saved rows go with it

When `scripts/dev-data.cjs delete` removes a pipeline, directly or with its user, it SHALL delete that pipeline's
`node_snapshots` rows in the same transaction. A refused delete SHALL leave them unchanged.

#### Scenario: The saved rows of a deleted pipeline are removed

- **WHEN** a recorded pipeline, or a recorded user who owns one, is deleted
- **THEN** no `node_snapshots` row with that pipeline id remains
- **AND** the saved rows of every other pipeline are unchanged
