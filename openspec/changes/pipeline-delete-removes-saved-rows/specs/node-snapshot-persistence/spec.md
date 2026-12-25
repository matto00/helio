## ADDED Requirements

### Requirement: Saved rows are deleted with their pipeline

Every application path that deletes a pipeline SHALL delete all of that pipeline's `node_snapshots` rows in the same
transaction, before the pipeline row, for step-bound and root-bound nodes alike. This SHALL hold for a database role that is
subject to row-level security. A caller who does not own the pipeline SHALL delete neither the pipeline nor its rows.

#### Scenario: A deleted pipeline leaves no saved rows

- **WHEN** the owner deletes a pipeline whose runs saved rows for a step and for a root
- **THEN** no `node_snapshots` row with that pipeline id remains
- **AND** the rows of the owner's other pipelines are unchanged

#### Scenario: A tag teardown leaves no saved rows

- **WHEN** a tag teardown commits and deletes tagged pipelines that have saved rows
- **THEN** no `node_snapshots` row with one of those pipeline ids remains

#### Scenario: Refused, dry and non-owner deletes keep the rows

- **WHEN** a teardown is a dry run or is blocked, or a user with a grant but without ownership calls the delete
- **THEN** the pipeline and its saved rows are unchanged

### Requirement: A late write cannot bring saved rows back

A run or a backfill that writes saved rows SHALL hold a lock on the pipeline row that conflicts with the pipeline's deletion,
from before its access or run check until its commit. The deletion SHALL take its lock on the pipeline row before it deletes the
saved rows.

#### Scenario: The write commits first

- **WHEN** a run or a backfill is writing a pipeline's rows and the pipeline is deleted meanwhile
- **THEN** the delete waits for the write, and no `node_snapshots` row with that pipeline id remains

#### Scenario: The delete commits first

- **WHEN** a pipeline's deletion is in progress and a run or a backfill tries to write its rows
- **THEN** the write waits for the delete, writes nothing, and no `node_snapshots` row with that pipeline id remains
