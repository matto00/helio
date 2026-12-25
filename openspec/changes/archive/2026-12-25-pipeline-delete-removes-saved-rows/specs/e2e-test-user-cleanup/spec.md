## ADDED Requirements

### Requirement: The cleanup removes the saved rows of the users' pipelines

The deletion transaction for recorded throwaway users SHALL delete the `node_snapshots` rows of every pipeline those users own,
before it deletes the pipelines, selecting only by the recorded users' exact ids.

#### Scenario: A cleaned-up user leaves no saved rows

- **WHEN** the cleanup deletes a recorded user who owns a pipeline with saved rows
- **THEN** no `node_snapshots` row with that pipeline id remains
