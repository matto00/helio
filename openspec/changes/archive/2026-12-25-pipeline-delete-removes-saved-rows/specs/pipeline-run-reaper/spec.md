## MODIFIED Requirements

### Requirement: First terminal write wins

A run's terminal outcome SHALL be written only while the run is still non-terminal. If a reaped run's execution
later finishes, its outcome SHALL NOT overwrite the `failed` row, the pipeline's last-run fields, node snapshots,
history, alert state, binary references, Output schemas, the schema-drift baseline, or the rows of any dataset the
pipeline writes back to. That late outcome SHALL be logged at WARN.

Whether the run is still open SHALL be checked inside the same database transaction as each node's snapshot,
history and payload write, and that check SHALL hold the run against a concurrent reap or pipeline delete until the
transaction commits. The run's own successful terminal write SHALL NOT count as the run being closed for this check.
A node write whose check finds the run finalized by anything else, or gone, SHALL write nothing for that node, and
no later node SHALL be written by that execution. The execution SHALL then publish no `succeeded` event, unless the
run's own `succeeded` terminal write had already won and the pipeline was deleted after it (see below).

Output schemas, binary references, alert evaluation and the schema-drift baseline SHALL be written only after the
run's own `succeeded` terminal write has won; an execution whose terminal write lost SHALL write none of them and
SHALL log that at WARN.

The write-back transaction SHALL check that the run is still open inside that same transaction, before any write,
and a reap SHALL NOT finalize a run while its write-back transaction is open (the reaper skips that run and reaps it
on a later tick, without waiting). A write-back whose check finds the run closed or gone SHALL write nothing and SHALL
be a late finish, not a write-back failure: no `failed` terminal write and no event.

A late finisher SHALL answer 404 (`Pipeline not found`) when its pipeline was deleted while it executed and before
its own `succeeded` terminal write committed, and 409 when its run was finalized by a reap while the pipeline still
exists.

Once a run's own `succeeded` terminal write has won, a later deletion of its pipeline SHALL NOT change the run's
answer: wherever that deletion lands relative to the run's remaining writes, the execution SHALL answer success and
publish exactly one `succeeded` event, after its remaining writes have settled. Writes for the deleted pipeline that
had not yet happened SHALL be skipped, never re-created; a failure of such a write SHALL NOT surface to the caller.
This applies only when the pipeline no longer exists: a failure of the success chain while the pipeline still exists
SHALL surface exactly as it would without a deletion.

#### Scenario: Stalled instance finishes after its run was reaped
- **WHEN** a run is reaped and its execution then succeeds
- **THEN** the run stays `failed`, and no snapshot, history or write-back dataset row is written by that execution
- **AND** the execution answers 409

#### Scenario: Reap lands after the early open-check but before a node's snapshot write
- **WHEN** a run passes the open-check before its success chain, and is then reaped before a materialized node's
  snapshot transaction begins
- **THEN** that node's snapshots, history and payload are not written, the run stays `failed`, no `succeeded` event
  is published, and the execution answers 409

#### Scenario: Reap lands after the early open-check but before the write-back
- **WHEN** a run passes the open-check, and is then reaped before its write-back transaction begins
- **THEN** no write-back row, node snapshot, binary reference, Output schema, alert event or schema-drift baseline is
  written by that execution, the run stays `failed`, no `succeeded` or `failed` event is published by it, and it
  answers 409

#### Scenario: Reap lands after the write-back committed but before the run's own terminal write
- **WHEN** a run's write-back transaction committed while the run was open, and the run is then reaped before its
  own `succeeded` terminal write
- **THEN** the write-back rows committed while the run was open remain, no binary reference, Output schema, alert
  event or schema-drift baseline is written by that execution, the run stays `failed`, no event is published by it,
  and it answers 409

#### Scenario: Healthy run whose own terminal write lands before its node writes
- **WHEN** a run that was never reaped has its own `succeeded` terminal write committed before some of its node
  snapshot writes
- **THEN** every materialized node's snapshots, history and payload are written, a `succeeded` event is published,
  and the run is `succeeded`

#### Scenario: Reap lands after the last node's write
- **WHEN** a run is reaped after its last materialized node was written but before its own terminal write
- **THEN** the run stays `failed`, no `succeeded` event is published, and the execution answers 409

#### Scenario: Reap attempted while a node's snapshot transaction is open
- **WHEN** a reap targets a run whose node snapshot transaction has already confirmed the run open
- **THEN** the reap waits until that transaction commits, and then finalizes the run as `failed`

#### Scenario: Pipeline deleted while its run executes
- **WHEN** a real run is admitted, its pipeline is deleted (cascading the run row) before the run's own `succeeded`
  terminal write commits, and the execution then succeeds
- **THEN** it answers 404 `Pipeline not found: <id>` and publishes no `succeeded` event, wherever the deletion lands
- **AND** this holds also when a later write of the success chain (for example a node snapshot write refused by the run guard) fails because
  the pipeline is gone
- **AND** when the deletion lands before the early open-check, that execution writes nothing
- **AND** when it lands later, no node is written after the deletion; node snapshots, history and payload rows
  already committed before it go with the pipeline, while write-back dataset rows committed before it remain

#### Scenario: Pipeline deleted after the run's own succeeded write won
- **WHEN** a real run's own `succeeded` terminal write commits, and its pipeline is then deleted before, between or
  after the run's node writes
- **THEN** the execution answers success and publishes exactly one `succeeded` event
- **AND** no node is written after the deletion is observed; node snapshots, history and payload rows already
  committed before it go with the pipeline, while write-back dataset rows committed before it remain
- **AND** a later write that fails because the pipeline is gone (for example a binary reference) does not surface

#### Scenario: Success-chain failure while the pipeline still exists
- **WHEN** a run's own `succeeded` terminal write has won and a later write of its success chain fails while the
  pipeline still exists
- **THEN** that failure surfaces exactly as it does without any deletion

#### Scenario: Reap attempted while a write-back transaction is open
- **WHEN** a stale run's write-back transaction has confirmed the run open and a reap pass runs
- **THEN** the reap does not wait and does not finalize that run, the write-back commits, and a later reap pass that
  still finds the run stale finalizes it as `failed`

#### Scenario: Write-back racing a workspace teardown
- **WHEN** a run's write-back to a dataset races a workspace teardown of a tag holding both the pipeline and that
  dataset
- **THEN** both complete or fail cleanly, with no deadlock
