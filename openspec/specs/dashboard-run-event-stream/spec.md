# dashboard-run-event-stream Specification

## Purpose
One long-lived event stream that tells an open page about finished runs of all the pipelines it shows, with access checked per pipeline for
as long as the stream is open.

## Requirements

### Requirement: One stream carries the finished runs of many pipelines
`POST /api/run-events` SHALL take 1 to 100 distinct pipeline ids and answer `text/event-stream`. The stream SHALL send every terminal run status
(`succeeded`, `failed`, `dry_run`) of the caller's accessible pipelines among them, each with its pipeline id and run id, and SHALL stay
open after a terminal status. It SHALL NOT send non-terminal statuses or error text. A malformed request SHALL be `400` or `413`.

#### Scenario: Several runs on one stream
- **WHEN** a stream is open for pipelines A and B, and A finishes twice and B once
- **THEN** the stream delivers three `run-status` events naming their pipeline and run, and is still open

#### Scenario: A finished run on another backend instance
- **WHEN** a run finishes on one backend instance and the stream is held by another
- **THEN** the stream delivers its event

### Requirement: The stream starts with the latest finished runs
After registering the subscriber, the stream SHALL first send, for every accessible pipeline, its latest succeeded and its latest finished run (by completion) with their age, or
that it has none. A run that finishes between registering and reading SHALL NOT be lost.

#### Scenario: Reconnect after a missed run
- **WHEN** a run finished while the page had no stream, and the page opens one
- **THEN** the first event names that run

#### Scenario: A newer run is still going
- **WHEN** a pipeline's newest run is queued or running and an earlier one has finished
- **THEN** the first event names the finished one

#### Scenario: A failed or dry run followed a missed success
- **WHEN** a run succeeded while the page had no stream, and a failed run or a dry run ended after it
- **THEN** the first event names the succeeded run too, and the cards show its rows

### Requirement: Access is checked for each pipeline while the stream is open
The stream SHALL carry only pipelines that the caller owns or holds a named grant on. An unknown and a forbidden pipeline SHALL be
indistinguishable. No event of a pipeline SHALL be sent when the last check of the caller's session and access is older than 5 seconds, and both
SHALL be checked at least every 15 seconds. A pipeline the caller lost SHALL be unsubscribed; when the session or token no longer
resolves, or a check fails, the stream SHALL end.

#### Scenario: A share is taken away
- **WHEN** a grantee's access to pipeline A is removed while the stream is open, and A finishes a run more than 5 seconds later
- **THEN** no event of A is sent, A is unsubscribed within 15 seconds, and events of the other pipelines still arrive

#### Scenario: Signing out
- **WHEN** the session ends (sign-out or expiry) while the stream is open
- **THEN** no event is sent more than 5 seconds later, and the stream ends within 15 seconds

#### Scenario: Unknown and forbidden look the same
- **WHEN** one caller asks for an id that does not exist and another for a pipeline they may not see
- **THEN** both get the same answer: `200` and a stream without that pipeline

### Requirement: The stream's lifetime and number are bounded
The stream SHALL send a comment after 15 seconds of silence, ask the page to reopen before it ends, and end itself within 270 seconds. One
account (a user, however they signed in) SHALL hold at most 20 such streams on one backend instance; a further one SHALL be `429` with `Retry-After`. A closed or dead
connection SHALL be unsubscribed. A stream whose reader is too slow SHALL be ended rather than silently lose an event.

#### Scenario: Planned reopening
- **WHEN** a stream has been open for its full lifetime
- **THEN** the page was asked to reopen first, and a run that finishes meanwhile is announced once

#### Scenario: Too many streams
- **WHEN** an account opens a 21st stream on one instance
- **THEN** the answer is `429` with `Retry-After`, and closing one makes room again
