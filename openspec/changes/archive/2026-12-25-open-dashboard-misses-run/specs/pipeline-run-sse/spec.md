## ADDED Requirements

### Requirement: A dashboard compares with the latest run after its subscription is open
Each time the dashboard's shared run subscription is accepted, the dashboard SHALL then read the pipeline's latest persisted run
and announce it to its listeners if it is terminal, was not known before, and was not announced before. A `succeeded` run found
this way SHALL be announced when its own event arrives, or after 2 seconds if no such event has arrived. When the
page knows no run of the pipeline and no earlier read was answered, the dashboard SHALL first read the latest run before
opening the subscription and adopt it without announcing it. A return to a dashboard and a reconnect SHALL issue one latest-run read, a first connect at most two.

#### Scenario: A run finishes while the stream is opening on a first connect
- **WHEN** the dashboard has read the latest run and a new run succeeds before the event stream is accepted
- **THEN** the listeners are told once about the new run

#### Scenario: The pipeline's first ever run finishes while the stream is opening
- **WHEN** the read before the stream found no run, or a run still in progress, and that run has succeeded by the time the
  stream is accepted
- **THEN** the listeners are told once

#### Scenario: A run finishes while the stream is opening on a reconnect
- **WHEN** the dashboard already knows a run, is reconnecting, and a new run succeeds before the event stream is accepted
- **THEN** the listeners are told once about the new run, and one latest-run read was made

#### Scenario: The record is ahead of the stored rows
- **WHEN** the comparison finds a run that has succeeded while its rows are still being stored, and its event arrives within 2
  seconds
- **THEN** the listeners are told once, when the event arrives and not before

#### Scenario: Storing the rows takes longer than the wait
- **WHEN** the comparison finds a run that has succeeded, no event arrives within 2 seconds, and its event arrives later
- **THEN** the listeners are told after 2 seconds and once more when the event arrives

#### Scenario: Returning to a pipeline that had not run
- **WHEN** the page has read that a pipeline has no run, the user leaves and returns, and no run has happened
- **THEN** the return makes one latest-run read and no listener is told

#### Scenario: Plain page load
- **WHEN** a dashboard is opened for a pipeline whose latest run succeeded earlier, and no run finishes meanwhile
- **THEN** no listener is told

### Requirement: A run that was only adopted is still announced by its event
A run that a dashboard adopted as its starting point without telling its listeners SHALL be announced when that run's own
terminal event arrives afterwards. A run that was announced SHALL NOT be announced again because the latest-run record names it.

#### Scenario: The event of an adopted run arrives later
- **WHEN** the first latest-run read names a succeeded run whose event has not been published yet, and the event then arrives
- **THEN** the listeners are told once

#### Scenario: Two runs end close together
- **WHEN** run B and then run A are announced from the stream, and the next latest-run read names B
- **THEN** B is not announced again

## MODIFIED Requirements

### Requirement: SSE subscriber receives events published after connection opens
A client that connects to `run-events` before a run is posted SHALL receive all subsequent
status events for that pipeline in order. A subscriber whose connection is (re)established —
including the reconnect a fan-out consumer performs after every terminal event — SHALL also be
reconciled against the pipeline's actual latest persisted run outcome, so that a run which reaches
a terminal status while no subscriber was live (the gap between the old connection closing and the
new one registering, or before any subscriber ever connects) is never permanently lost. This
reconciliation SHALL be based on the durably persisted `pipeline_runs` record, not on the ephemeral
event stream, and SHALL hold when the run executed on a different backend instance than the one
serving the (re)connecting subscriber's stream (see the cross-instance-delivery requirement below).

A run outcome already delivered to a listener — whether via the live event stream or via
reconciliation — SHALL NOT be redelivered for the same run, except that a `succeeded` outcome delivered from the
persisted record SHALL be delivered once more when that run's own event arrives afterwards, because the event shows
that the run's rows were still being stored when the record was read.

#### Scenario: Subscriber receives full event sequence for a run
- **WHEN** a client connects to `run-events`, then `POST /api/pipelines/:id/run` is called
- **THEN** the SSE stream delivers `queued`, `running`, and `succeeded` (or `failed`) events in order

#### Scenario: No events received for a different pipeline
- **WHEN** a client subscribes to pipeline A's run-events, and a run is posted for pipeline B
- **THEN** the client for pipeline A receives no events

#### Scenario: A run completing during a reconnect gap is still observed
- **GIVEN** a subscriber's connection has closed after a prior run's terminal event and has not
  yet reopened
- **WHEN** a second run is posted and reaches a terminal `succeeded` status entirely within that
  gap
- **THEN** the subscriber, once its connection is reestablished, still learns that the second run
  succeeded — without requiring a page reload or a third run

#### Scenario: A run's outcome is not redelivered
- **GIVEN** a subscriber already learned a given run's `succeeded` outcome
- **WHEN** the subscriber's connection reconnects again with no new run having completed
- **THEN** the subscriber's listener is not invoked again for that same run

