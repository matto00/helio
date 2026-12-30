## MODIFIED Requirements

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
