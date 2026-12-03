## ADDED Requirements

### Requirement: Run-status hook reconnects after a dropped stream and reports a stale state
While `active`, `usePipelineRunEvents` SHALL treat a stream that ends or errors before a terminal
event (and a failed or non-SSE connection attempt) as a drop: it SHALL set `stale` to `true`, keep
the last known status, and reconnect with bounded exponential backoff (1 s doubling, capped at
30 s). A `401`, `403` or `404` from the stream SHALL be treated as permanent (stale, no retry).
On each reconnect it SHALL first open the stream and, once the response is validated, when a run
id was observed on a received event, read that run's record; when the record is terminal it SHALL
apply it as the terminal outcome and close the stream. `onTerminal` SHALL fire at most once per
watched run, whether the terminal outcome came from the record or the stream. A validated stream
SHALL clear `stale`. Deactivation or unmount SHALL cancel any pending reconnect.

#### Scenario: Stream ends mid-run
- **WHEN** the run-events stream ends after a `running` event and before a terminal event
- **THEN** the hook reports `stale: true` with status `running`, and reconnects after the backoff

#### Scenario: Run finished while disconnected
- **WHEN** the hook reconnects and the watched run's record has status `succeeded`
- **THEN** the hook reports `succeeded`, calls `onTerminal` once, and does not reopen the stream

#### Scenario: Terminal published while reconnecting is not lost
- **WHEN** the watched run's terminal event is published after its record was last read as `running` but after the new subscription opened
- **THEN** the hook reports the terminal status and calls `onTerminal` once

#### Scenario: Permanent refusal stops retrying
- **WHEN** a reconnect attempt receives `404`
- **THEN** the hook reports `stale: true` and makes no further connection attempt

#### Scenario: Reconnected stream clears the stale state
- **WHEN** a reconnect yields a valid `text/event-stream` response
- **THEN** the hook reports `stale: false`

### Requirement: Run-status chip shows a reconnecting state instead of a frozen one
When the run-status stream is stale and the displayed status is `queued` or `running`, the pipeline
run-status chip (desktop spine header and mobile header) SHALL show that live updates are
reconnecting, in its visible label and its accessible name. When the run POST's result is terminal
and the stream's status is not, the chip SHALL show the POST's result, stale or not.

#### Scenario: Stale running status
- **WHEN** the displayed status is `running` and the stream is stale
- **THEN** the chip reads `Running… (reconnecting)` and its accessible name says live updates are reconnecting

#### Scenario: Run POST result wins over a stale stream
- **WHEN** the stream's status is `running` (stale or not) and the run POST's result is `succeeded`
- **THEN** the chip shows the succeeded status with no reconnecting marker
