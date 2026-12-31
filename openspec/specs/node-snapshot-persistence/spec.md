# node-snapshot-persistence Specification

## Purpose
Node snapshots hold the latest materialized rows for a pipeline node, keyed by
node rather than by a standalone DataType, so Outputs on the same node share one
snapshot.

## Requirements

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

### Requirement: Saved rows are deleted with the last Output of their node

When a transaction deletes an Output, directly or by a cascade, and no Output is on that Output's node when the transaction
ends, the system SHALL delete that node's `node_snapshots` rows in the same transaction. This SHALL hold for step-bound and root-bound nodes, for a
database role that is subject to row-level security, and for a pipeline the caller does not own. Rows of a node that has an
Output when the transaction ends SHALL be kept, whether that Output is old or was created in the same transaction. Rows of nodes the delete did not touch SHALL be unchanged.

#### Scenario: Deleting the only Output of a node

- **WHEN** an Output is deleted and it was the only Output on its node
- **THEN** no `node_snapshots` row of that node remains, and the pipeline's other nodes keep their rows

#### Scenario: Another Output still uses the node

- **WHEN** one of two Outputs on the same node is deleted
- **THEN** the node's rows are unchanged and the remaining Output returns them

#### Scenario: One save replaces the node's Output

- **WHEN** one draft save removes the only Output of a node and adds another Output on the same node
- **THEN** the node's rows are unchanged and the new Output returns them
- **AND** after an Undo of that save the restored Output returns them too

#### Scenario: Deleting a step

- **WHEN** a step with Outputs is deleted, together with the side branches the delete removes
- **THEN** no saved row of a removed step remains, and the surviving steps keep theirs

#### Scenario: Deleting a source that feeds one of several roots

- **WHEN** the owner of a source deletes it and it feeds one of several roots of a pipeline owned by another user
- **THEN** no saved row of that root or of its steps remains, and the other roots keep theirs

#### Scenario: A draft save removes a step or an Output

- **WHEN** a draft save removes a step or an Output under a root it keeps
- **THEN** no saved row of a node that has no Output left remains

#### Scenario: A refused or rolled-back delete

- **WHEN** the transaction that deletes an Output rolls back
- **THEN** the saved rows are unchanged

### Requirement: A run writes rows only for a node that still has an Output

A run or a backfill SHALL check, in the transaction that writes a node's rows and under its lock on the pipeline row, that an
Output is still on the node. When there is none it SHALL write no saved row, history point or payload for that node, and the
run SHALL continue. History points SHALL be written only for Outputs that still exist.

#### Scenario: The delete commits first

- **WHEN** a step, an Output, a root or a source is being deleted and a run or a backfill tries to write the node's rows
- **THEN** the write waits for the delete, and no saved row of the node remains

#### Scenario: The write commits first

- **WHEN** a run or a backfill is writing a node's rows and the node's last Output is deleted meanwhile
- **THEN** the delete waits for the write, and no saved row of the node remains

#### Scenario: One of two Outputs is deleted during a run

- **WHEN** one of two Outputs on a node is deleted after the run listed its Outputs
- **THEN** the run writes the node's rows and a history point for the remaining Output only
