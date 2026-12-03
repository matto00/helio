## ADDED Requirements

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
