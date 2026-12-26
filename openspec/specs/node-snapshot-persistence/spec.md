# node-snapshot-persistence Specification

## Purpose
Node snapshots hold the latest materialized rows for a pipeline node, keyed by
node rather than by a standalone DataType, so Outputs on the same node share one
snapshot.

## Requirements

### Requirement: Node snapshots are replace-per-run, latest-only
The system SHALL persist the rows produced at a materialized node keyed by
`(pipeline_id, node_step_id NULL-able)`, overwriting the prior snapshot on each
run, with no run history retained.

#### Scenario: A materialized node's snapshot is overwritten on the next run
- **WHEN** a pipeline runs a second time
- **THEN** the node's prior snapshot rows are replaced by the new run's rows

### Requirement: Only materialized nodes persist a snapshot
The system SHALL persist a node snapshot only for nodes with at least one
Output attached; non-materialized frames are not persisted.

#### Scenario: Two Outputs on the same node share one snapshot
- **WHEN** two Outputs are attached to the same pipeline node
- **THEN** both resolve their rows from the same single node snapshot

### Requirement: Node snapshots inherit Outputs' sharing-aware ACL
The system SHALL authorize read access to a node snapshot using the same
sharing-aware access check as the Outputs attached to that node.

#### Scenario: Cross-tenant denial
- **WHEN** a user with no ownership or grant on the pipeline attempts to read a
  node snapshot
- **THEN** the request is denied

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

### Requirement: Stored rows holding U+FFFF are readable
The system SHALL read back unchanged a text value or a name holding U+FFFF from every stored row and schema that allows
one: saved pipeline rows, saved run payloads, Output history, dataset rows stored before writes were checked, and the
stored schema of a source or an Output. A copy of such a value that the system stores itself (an assistant conversation, an
authoring conversation, the undo journal) SHALL read back too. A run over rows a source read handed over with the character
in them SHALL NOT fail because of it, unless the run writes it into a dataset.

#### Scenario: An assistant conversation quotes such a cell
- **WHEN** an assistant tool result holds a sample row with U+FFFF and the conversation is saved
- **THEN** the conversation can be opened and continued

#### Scenario: A source's rows hold U+FFFF
- **WHEN** a pipeline reads a REST source whose JSON holds U+FFFF, written as an escape, in a value and in a field name
- **THEN** the run succeeds, the Output's rows and its stored payload return the value and the name unchanged, and so does a dashboard
  panel on an Output whose own settings do not name that field

#### Scenario: A dataset row stored before the check
- **WHEN** a dataset already holds a row with U+FFFF in a cell
- **THEN** its rows, its preview and a run read it, more rows can be appended, and the cell can be edited or the row
  deleted
