## MODIFIED Requirements

### Requirement: Node snapshots are replace-per-run, latest-only
The system SHALL persist the rows produced at a materialized node keyed by
`(pipeline_id, node_step_id NULL-able)`, overwriting the prior snapshot on each
run, with no run history retained. A write SHALL change only the rows whose content differs, add the missing ones and remove the
surplus, all in one transaction: a reader sees the rows of one run, never a mix. A write that finds nothing different SHALL write no row.

#### Scenario: A materialized node's snapshot is overwritten on the next run
- **WHEN** a pipeline runs a second time
- **THEN** the node's prior snapshot rows are replaced by the new run's rows

#### Scenario: One row changes
- **WHEN** a run's rows differ from the saved ones in a single row
- **THEN** only that row is written, the others keep their row ids, and the node's rows equal the run's rows

#### Scenario: Nothing changes
- **WHEN** a run's rows equal the saved ones
- **THEN** no saved row is written, and the run still succeeds, sets the last run time, adds its Output history point, evaluates alerts and tells open pages

#### Scenario: Fewer or more rows
- **WHEN** a run has fewer or more rows than are saved
- **THEN** the saved rows equal the run's rows and are numbered from 0 without gaps

#### Scenario: Two runs of one pipeline write at the same time
- **WHEN** a manual run and a live run write the same node together
- **THEN** the saved rows are those of one of them, complete
