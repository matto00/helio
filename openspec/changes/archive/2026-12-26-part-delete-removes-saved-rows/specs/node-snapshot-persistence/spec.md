## ADDED Requirements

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
