# pipeline-run-status-ui Specification

## Purpose
TBD - created by archiving change run-status-indicator. Update Purpose after archive.

## Requirements

### Requirement: usePipelineRunEvents hook manages SSE connection lifecycle
The frontend SHALL provide a `usePipelineRunEvents(pipelineId: string, active: boolean)` hook that
opens an `EventSource` to `GET /api/pipelines/:id/run-events` when `active` is `true`. The hook
SHALL parse each `run-status` event's JSON data and return `{ status, rowCount, errorLog }`. On a
terminal event (`succeeded`, `failed`, `dry_run`) the hook SHALL close the connection automatically.
When `active` transitions to `false` the hook SHALL close any open connection.

#### Scenario: Hook opens SSE connection when active becomes true
- **WHEN** `usePipelineRunEvents` is called with `active: true`
- **THEN** an `EventSource` is created targeting `/api/pipelines/:id/run-events`

#### Scenario: Hook returns status from received events
- **WHEN** the SSE stream emits a `run-status` event with `{ status: "running" }`
- **THEN** the hook's returned `status` value is `"running"`

#### Scenario: Hook closes connection on terminal event
- **WHEN** the SSE stream emits `{ status: "succeeded" }`
- **THEN** the `EventSource` is closed

#### Scenario: Hook closes connection when active flips to false
- **WHEN** `active` changes from `true` to `false`
- **THEN** any open `EventSource` is closed

#### Scenario: Hook surfaces rowCount on succeeded event
- **WHEN** the SSE stream emits `{ status: "succeeded", rowCount: 42 }`
- **THEN** the hook's returned `rowCount` is `42`

#### Scenario: Hook surfaces errorLog on failed event
- **WHEN** the SSE stream emits `{ status: "failed", errorLog: "Division by zero" }`
- **THEN** the hook's returned `errorLog` is `"Division by zero"`

### Requirement: StatusBadge renders running and queued transient states
The `StatusBadge` component SHALL render a spinner animation for the `running` status and a pulsing
indicator for the `queued` status, in addition to the existing `succeeded`, `failed`, and `dry_run`
static states.

#### Scenario: Running status shows spinner
- **WHEN** `StatusBadge` receives `status="running"`
- **THEN** the badge renders with a spinner element and appropriate accessible label

#### Scenario: Queued status shows pulsing indicator
- **WHEN** `StatusBadge` receives `status="queued"`
- **THEN** the badge renders with a pulsing/animated indicator

#### Scenario: Succeeded status unchanged from prior behavior
- **WHEN** `StatusBadge` receives `status="succeeded"`
- **THEN** the badge renders the checkmark style as before

#### Scenario: Failed status unchanged from prior behavior
- **WHEN** `StatusBadge` receives `status="failed"`
- **THEN** the badge renders the error style as before

### Requirement: PipelineDetailPage wires SSE hook and shows live run status
`PipelineDetailPage` SHALL activate `usePipelineRunEvents` immediately when a run is submitted and
display the streaming status inline. On a terminal SSE event the page SHALL refresh run history.
The run button SHALL remain disabled while `status` is `queued` or `running`.

#### Scenario: Run button disabled during active run
- **WHEN** `status` is `running` or `queued`
- **THEN** the Run and Dry Run buttons are disabled

#### Scenario: Run history refreshes after terminal SSE event
- **WHEN** the SSE stream emits `succeeded`, `failed`, or `dry_run`
- **THEN** `fetchPipelineRunHistory` is dispatched so the history panel reflects the new record

#### Scenario: Succeeded state shows row count
- **WHEN** `status` is `succeeded` and `rowCount` is available
- **THEN** the inline status label includes the row count

#### Scenario: Failed state shows error message
- **WHEN** `status` is `failed` and `errorLog` is non-empty
- **THEN** the inline status label includes the error message

### Requirement: usePipelineRunEvents surfaces per-node progress without disturbing run-level state

`usePipelineRunEvents` SHALL recognize a `node-progress` SSE event (carrying `nodeId` and a per-node
`rowCount`) as distinct from the run-level `status`/`rowCount` fields it already exposes. A
`node-progress` event SHALL NOT change the hook's `status` or `rowCount` fields, and SHALL NOT be
treated as a terminal event (the connection stays open). The hook SHALL expose the most recently
received `node-progress` event's `nodeId` and row count via new fields (e.g. `nodeId`,
`nodeRowCount`), independent of the existing `status`/`rowCount`/`errorLog` fields.

#### Scenario: A node-progress event updates only the new per-node fields

- **WHEN** the SSE stream emits `{ status: "node-progress", nodeId: "step-123", rowCount: 42 }`
  while the hook's `status` currently holds `"running"`
- **THEN** the hook's `status` remains `"running"` and its run-level `rowCount` is unchanged
- **AND** the hook's `nodeId` becomes `"step-123"` and its `nodeRowCount` becomes `42`

#### Scenario: A node-progress event does not close the connection

- **WHEN** the SSE stream emits a `node-progress` event
- **THEN** the `EventSource` remains open and continues to receive further events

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
