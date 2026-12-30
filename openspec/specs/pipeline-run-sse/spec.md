# pipeline-run-sse Specification

## Purpose
Stream pipeline run-status events to authorized clients over `GET /api/pipelines/:id/run-events` (SSE), with
sharing-aware access control and no internal-error leakage.

## Requirements

### Requirement: SSE endpoint streams run status events for a pipeline
The backend SHALL expose `GET /api/pipelines/:id/run-events` as a Server-Sent Events endpoint using
Pekko HTTP `EventStreamMarshalling`. The response content type SHALL be `text/event-stream`. Each
event SHALL have `event: run-status` and a JSON `data` payload with at minimum a `status` field.
The stream SHALL remain open until a terminal status (`succeeded`, `failed`, or `dry_run`) is
emitted or the client disconnects.

Access SHALL be granted to the pipeline owner, editor grantees, and viewer grantees. Unauthenticated
requests SHALL receive `404 Not Found`. Authenticated users with no grant SHALL receive `404 Not Found`
(no existence leak). There is no public-viewer (anonymous) path for pipeline SSE.

#### Scenario: Owner can subscribe to SSE stream
- **WHEN** the pipeline owner issues `GET /api/pipelines/:id/run-events`
- **THEN** the response status is `200 OK` and content-type is `text/event-stream`

#### Scenario: Viewer grantee can subscribe to SSE stream
- **WHEN** a user with a viewer grant issues `GET /api/pipelines/:id/run-events`
- **THEN** the response status is `200 OK` and content-type is `text/event-stream`

#### Scenario: Editor grantee can subscribe to SSE stream
- **WHEN** a user with an editor grant issues `GET /api/pipelines/:id/run-events`
- **THEN** the response status is `200 OK` and content-type is `text/event-stream`

#### Scenario: No-grant user receives 404 on SSE
- **WHEN** an authenticated user with no grant issues `GET /api/pipelines/:id/run-events` for a pipeline
  they do not own
- **THEN** the response is `404 Not Found`

#### Scenario: Terminal event closes the stream
- **WHEN** a `succeeded`, `failed`, or `dry_run` status event is published for a pipeline
- **THEN** the SSE stream completes after emitting that event

#### Scenario: Unknown pipeline returns 404
- **WHEN** `GET /api/pipelines/:id/run-events` is called with a non-existent pipeline id
- **THEN** the response is `404 Not Found`

### Requirement: PipelineRunRegistry publishes status events at each run transition
The backend SHALL maintain an in-memory registry (`PipelineRunRegistry`) keyed by pipeline ID.
`PipelineRunRoutes` SHALL publish events to the registry at each status transition:
`queued` once the run has been admitted by the pipeline-run guard (the rate limit, and for a non-dry run the
concurrency cap) and before execution starts, `running` after the engine begins, one or more `node-progress`
events as the tree-walk engine completes each node (trunk and tails alike), and `succeeded` or
`failed` on completion, `dry_run` on successful dry-run completion. A submit rejected by the pipeline-run guard (a
`429`), or whose guard check itself fails, SHALL publish no event at all. A non-dry run whose execution
completes without exception but is blocked by an error-severity assertion failure (see
`pipeline-assert-fail-policy`) SHALL publish `failed`, not `succeeded`, with `errorLog` naming the
failing rule(s) — this is a terminal-status outcome distinct from an execution exception, but uses the
same `failed` event kind. A non-dry run whose deferred `upsertsource` write-back fails — whether reported as a failure
or raised as an exception — SHALL publish exactly one `failed` event. A terminal event (`succeeded`, `failed`,
`dry_run`) SHALL be published only after
that run's terminal writes have completed, so that any subscriber reacting to it reads the run's terminal status
from `GET /api/pipelines/:id/runs/latest` and, for `succeeded`, the run's materialized Output rows. Exactly one
terminal event SHALL still be published per run when a terminal write fails. `node-progress` is NOT a terminal status — the stream SHALL remain open
across it. Events SHALL be ephemeral — not persisted to the database.

#### Scenario: Queued event published before engine starts
- **WHEN** `POST /api/pipelines/:id/run` is received and the run is admitted by the pipeline-run guard
- **THEN** a `queued` event is published to the registry for that pipeline ID before the engine starts

#### Scenario: Guard-rejected submit publishes no event
- **WHEN** a submit is rejected with `429` by the pipeline-run rate limit or concurrency cap
- **THEN** no event is published to the registry for that submit, and an open subscriber's stream stays open to
  receive any other run's events

#### Scenario: Running event published when engine starts
- **WHEN** the in-process engine begins executing steps
- **THEN** a `running` event is published to the registry for that pipeline ID

#### Scenario: Succeeded event carries row count
- **WHEN** a non-dry run completes successfully with N result rows and is not blocked by an
  error-severity assertion failure
- **THEN** a `succeeded` event is published with `rowCount: N`

#### Scenario: Failed event carries error message
- **WHEN** a run fails with an exception message
- **THEN** a `failed` event is published with `errorLog` containing the error message

#### Scenario: Write-back exception publishes exactly one failed event
- **WHEN** a non-dry run's engine execution succeeds but applying its deferred `upsertsource` write-back raises an
  exception
- **THEN** the run's record is persisted as `failed`, and then exactly one `failed` event is published whose
  `errorLog` names `upsertsource` without exposing the raw exception

#### Scenario: Dry-run emits dry_run terminal event
- **WHEN** `POST /api/pipelines/:id/run?dry=true` completes successfully
- **THEN** a `dry_run` event is published with `rowCount` equal to the result row count

#### Scenario: Run blocked by an error-severity assertion publishes failed, not succeeded
- **WHEN** a non-dry run completes execution without exception, but an `assert` step's error-severity
  rule fails
- **THEN** a `failed` event is published (not `succeeded`), with `errorLog` naming the failing rule

#### Scenario: node-progress event does not close the stream
- **WHEN** a `node-progress` event is published for a pipeline run
- **THEN** the SSE stream remains open and continues to accept further events

#### Scenario: Succeeded event is published only after the run's results are durable
- **WHEN** a subscriber receives a `succeeded` event for a run that has a persisted run record and immediately reads that pipeline's latest run and
  the run's materialized Output rows
- **THEN** the latest run is that run with status `succeeded`, and the Output rows are the ones that run produced

#### Scenario: Failed and dry_run events are published only after the terminal status is durable
- **WHEN** a subscriber receives a `failed` or `dry_run` event for a run that has a persisted run record and
  immediately reads that pipeline's run record for that run
- **THEN** the record already carries that terminal status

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

### Requirement: SSE access-check failures do not produce 500s for valid requests or leak internals
The `GET /api/pipelines/:id/run-events` access check (`pipelineExistsShared` and its repository chain) SHALL NOT
fail — and therefore SHALL NOT produce a `500` response — for any valid request: an authenticated owner or grantee
of an existing pipeline SHALL receive `200` with `text/event-stream`, and a missing or unauthorized pipeline SHALL
receive `404`, regardless of pipeline run state (never-run, running, completed, failed), authentication mode
(session cookie or personal access token), or concurrent open streams.

If the access check nonetheless fails with an unexpected internal error, the endpoint SHALL respond `500` with a
generic error body that does not include the exception message, and SHALL log the full exception with stack trace
server-side.

#### Scenario: Previously-500ing valid request returns a proper stream
- **WHEN** an authorized user requests `run-events` for an existing pipeline under the probe-confirmed conditions
  that previously produced a 500
- **THEN** the response is `200 OK` with content-type `text/event-stream`

#### Scenario: Internal guard failure returns generic 500 without exception detail
- **WHEN** the access-check future fails with an unexpected internal exception
- **THEN** the response is `500` and the response body does not contain the exception message, and the exception
  with stack trace is logged server-side

### Requirement: Run-status events carry per-node identity and row counts
The run SSE stream SHALL emit a row count for every evaluated node in the graph, keyed by node id, including nodes in every lane and rejoin steps. A disabled node SHALL continue to receive no row-count entry, unchanged. A failure event SHALL carry the failing node's lane path in the format specified by `pipeline-run-execution`.

#### Scenario: Counts are emitted for nodes in both lanes
- **WHEN** a pipeline with two sibling lanes is run
- **THEN** the stream carries a row count for every evaluated node in both lanes

#### Scenario: A disabled node in a lane gets no count entry
- **WHEN** a lane contains a disabled node
- **THEN** no row-count entry is emitted for it and its incoming frame passes through unchanged

#### Scenario: A tail node's progress is reported by node id

- **GIVEN** a pipeline with a tail attached to a mid-trunk node
- **WHEN** the pipeline runs and the tail is evaluated
- **THEN** a `node-progress` SSE event is emitted carrying the tail node's `nodeId` and its row count

### Requirement: Assertion results are keyed by node

`pipeline_run_assertions` rows SHALL be keyed by the step-tree node they were evaluated against
(via the existing `step_id` column), covering trunk and tail nodes alike.

#### Scenario: An assertion on a tail step is recorded against that tail's node

- **GIVEN** an assert step attached to a tail
- **WHEN** the pipeline runs and the assertion evaluates
- **THEN** the resulting `pipeline_run_assertions` row's `step_id` identifies the tail's own step,
  not the trunk node it branched from

### Requirement: Every live subscriber for a pipeline receives every published event
`PipelineRunRegistry` SHALL support multiple concurrent subscribers per pipeline ID. A `publish` call
SHALL deliver the event to every client currently subscribed to that single pipeline, not only the most
recently subscribed one, and every terminal event to each shared (multi-pipeline) subscription that carries the pipeline. A terminal event
SHALL end single-pipeline subscriptions and SHALL leave shared ones registered. Subscribing a second (or further) client for a pipeline ID that
already has live subscribers SHALL NOT remove or otherwise disrupt delivery to the existing subscriber(s), and a client that subscribes while a
terminal event is being delivered SHALL receive that event or stay registered for the next.

#### Scenario: Two concurrent subscribers both receive a published event
- **GIVEN** two independent clients have each subscribed to the same pipeline's run-events
- **WHEN** an event is published for that pipeline
- **THEN** both subscribers' streams receive the event

#### Scenario: A third subscriber joining does not disrupt existing subscribers
- **GIVEN** two clients are already subscribed to a pipeline's run-events
- **WHEN** a third client subscribes to the same pipeline, then an event is published
- **THEN** all three subscribers' streams receive the event

#### Scenario: A finished run ends only the single-pipeline subscription
- **GIVEN** a single-pipeline stream and a shared stream both carry pipeline A
- **WHEN** A finishes a run
- **THEN** both receive the event, the single-pipeline stream ends, and the shared one receives A's next run too

### Requirement: A subscriber connected to a different backend instance still receives events
Pipeline run-status events SHALL be delivered to every live subscriber for a pipeline regardless of
which backend instance executed the run and which backend instance holds that subscriber's connection,
when multiple instances share the same database. This delivery mechanism SHALL NOT bypass or weaken the
existing subscribe-time access control (`pipelineExistsShared`): only clients who already passed that
check ever receive event data, on any instance. No externally-reachable input (request parameter,
header, or otherwise) SHALL influence the cross-instance delivery channel used.

#### Scenario: Event published on one instance reaches a subscriber connected to another instance
- **GIVEN** two backend instances share one database, and a client's run-events connection is held open
  on instance B
- **WHEN** a pipeline run is executed and its status events are published on instance A
- **THEN** the subscriber connected to instance B receives those events

#### Scenario: Cross-instance delivery does not leak across pipelines or tenants
- **GIVEN** two backend instances share one database, with a subscriber on instance B for pipeline X
  only
- **WHEN** an event is published on instance A for a different pipeline Y that instance B's subscriber
  never subscribed to
- **THEN** the subscriber for pipeline X receives no event data for pipeline Y

### Requirement: Subscribers are cleaned up when their connection closes
When a subscribed client's stream terminates (client disconnect, or normal completion), the registry
SHALL remove that subscriber from the pipeline's live-subscriber set. A subsequently published event for
that pipeline SHALL NOT be delivered to the removed subscriber, and its removal SHALL NOT affect delivery
to any other still-live subscriber of the same pipeline.

#### Scenario: A disconnected subscriber no longer receives events, other subscribers unaffected
- **GIVEN** two clients are subscribed to the same pipeline's run-events
- **WHEN** one client disconnects, then an event is published for that pipeline
- **THEN** the disconnected client's stream is not delivered the event, and the still-connected client's
  stream still receives it

### Requirement: Idle run-events subscriptions receive a keep-alive comment
The `GET /api/pipelines/:id/run-events` stream SHALL emit an SSE comment frame (a line starting with
`:`) whenever no run-status event has been sent for the heartbeat interval (15 s by default), so an
open subscription is not closed by the server's connection idle-timeout while no run is in flight.
The stream SHALL also send one comment frame as soon as it opens, so a buffering proxy flushes the response headers
immediately. Heartbeats SHALL NOT delay or reorder run-status events and SHALL stop when the stream completes.

#### Scenario: Idle stream survives the server idle-timeout
- **WHEN** a client holds a run-events stream open with no run published for longer than the server
  idle-timeout
- **THEN** the stream is still open and the client has received at least one comment frame

#### Scenario: Opening frame flushes headers
- **WHEN** a client opens a run-events stream with no run in flight
- **THEN** a comment frame arrives immediately, without waiting for the heartbeat interval

#### Scenario: Terminal event still completes the stream
- **WHEN** a terminal status is published on a stream that has been receiving heartbeats
- **THEN** the client receives that `run-status` event and the stream completes

### Requirement: A dashboard compares with the latest run after its subscription is open
Each time the dashboard's shared run stream is accepted, the dashboard SHALL compare each pipeline's latest succeeded and latest finished run, which the
stream sends first, with what the page knows, and announce each to its listeners if it was not known before and was not announced before. A
`succeeded` run found this way SHALL be announced when its own event arrives, or after 2 seconds if no such event has arrived. When the page knows no run
of the pipeline, it SHALL adopt the run without announcing it, unless the run finished after the page began to watch the pipeline or up to 3 seconds before.
Neither a first connect, a return to a dashboard nor a reconnect SHALL need a separate latest-run read.

#### Scenario: A run finishes while the stream is opening on a first connect
- **WHEN** the dashboard has begun to watch a pipeline and a new run succeeds before the event stream is accepted
- **THEN** the listeners are told once about the new run

#### Scenario: The pipeline's first ever run finishes while the stream is opening
- **WHEN** the pipeline had no finished run when the dashboard began to watch it, and one has succeeded by the time the
  stream is accepted
- **THEN** the listeners are told once

#### Scenario: A run finishes while the stream is opening on a reconnect
- **WHEN** the dashboard already knows a run, is reconnecting, and a new run succeeds before the event stream is accepted
- **THEN** the listeners are told once about the new run

#### Scenario: The record is ahead of the stored rows
- **WHEN** the comparison finds a run that has succeeded while its rows are still being stored, and its event arrives within 2
  seconds
- **THEN** the listeners are told once, when the event arrives and not before

#### Scenario: Storing the rows takes longer than the wait
- **WHEN** the comparison finds a run that has succeeded, no event arrives within 2 seconds, and its event arrives later
- **THEN** the listeners are told after 2 seconds and once more when the event arrives

#### Scenario: Returning to a pipeline that had not run
- **WHEN** the page has learned that a pipeline has no run, the user leaves and returns, and no run has happened
- **THEN** no listener is told

#### Scenario: Plain page load
- **WHEN** a dashboard is opened for a pipeline whose latest run succeeded more than 3 seconds earlier, and no run finishes meanwhile
- **THEN** no listener is told

#### Scenario: A success followed by a failure while the page was away
- **WHEN** a known pipeline had a run that succeeded and then one that failed or a dry run, all while the page had no stream
- **THEN** the cards read the succeeded run's rows once the stream is back, also when the page has already learned of the later run in another way

### Requirement: A run that was only adopted is still announced by its event
A run that a dashboard adopted as its starting point without telling its listeners SHALL be announced when that run's own
terminal event arrives afterwards. A run that was announced SHALL NOT be announced again because the latest-run record names it, with one
exception: without a stream no event can say that a run's rows are stored, so a succeeded run that was announced from the record SHALL be announced once more
when the next latest-run read still names it as the newest succeeded one.

#### Scenario: The event of an adopted run arrives later
- **WHEN** the first latest-run read names a succeeded run whose event has not been published yet, and the event then arrives
- **THEN** the listeners are told once

#### Scenario: Two runs end close together
- **WHEN** run B and then run A are announced from the stream, and the next latest-run read names B
- **THEN** B is not announced again

#### Scenario: Rows are stored late and there is no stream
- **WHEN** the page has no stream, finds a succeeded run whose rows are still being stored, and announces it
- **THEN** the cards are refreshed once more at the next latest-run read, and not again after that
