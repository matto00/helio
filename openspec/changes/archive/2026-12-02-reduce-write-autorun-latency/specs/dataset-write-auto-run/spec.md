## ADDED Requirements

### Requirement: A due auto-run is submitted at its debounce deadline
The system SHALL, when a backend instance arms a pending auto-run through a dataset write's debounce upsert,
attempt to claim and fire that pipeline's write-armed row on that same instance at the row's fire time,
without waiting for the next scheduler tick. That attempt SHALL use the same atomic database claim statement,
scoped to that pipeline's write-armed row, and the same
`PipelineRunService.submit` path as the scheduler tick, so it can never produce a second run for a window
another instance (or the tick) has already claimed. The scheduler tick SHALL keep claiming due rows as a
backstop, and its cadence for scheduled pipelines SHALL NOT change. A guard-rejection re-arm SHALL NOT
schedule a deadline attempt, and no deadline attempt for any pipeline SHALL claim a guard re-armed row: its
re-attempts stay on the scheduler tick, so the existing retry spacing
(at least `max(Retry-After, scheduler tick)`) is unchanged.

#### Scenario: A single write is submitted shortly after its quiet window
- **WHEN** one row write is made to a dataset bound to an auto-runnable pipeline, with the default
  configuration, and no further write follows
- **THEN** the pipeline's auto-run is submitted within about one second after the debounce window
  elapses, independent of the scheduler tick's phase (p95 write->submission about 6 s at the 5 s default)

#### Scenario: Ten writes across two instances still give one run at the deadline
- **WHEN** ten row writes to the same dataset are split across two backend instances sharing one database
  within two seconds, and both instances attempt the claim at or after the window's fire time
- **THEN** exactly one run is submitted for each eligible downstream pipeline

#### Scenario: The tick still fires a row whose arming instance is gone
- **WHEN** a pending auto-run's arming instance stops before its deadline attempt runs
- **THEN** another instance's scheduler tick claims and fires the due row, exactly once

#### Scenario: A guard re-arm keeps tick-spaced retries
- **WHEN** a debounced auto-run is rejected by the pipeline-run guard and re-armed, with no further write
- **THEN** no deadline attempt is scheduled for the re-armed row, a deadline attempt for any other pipeline
  does not claim it, and its next attempt happens on a scheduler tick no earlier than the rejection's
  Retry-After, exactly as before this change

## MODIFIED Requirements

### Requirement: An auto-run that finds the pipeline already running fires after that run completes
When a debounced auto-run comes due while the same pipeline already has an active (not yet
completed) run, the system SHALL NOT submit a second concurrent run and SHALL NOT discard the
pending auto-run. The pending auto-run SHALL remain scheduled and SHALL fire exactly once on the
first fire attempt after the active run completes (a scheduler tick, or the arming instance's
queued deadline attempt for a write that landed during the run), still subject to the fire-time
eligibility re-check and the pipeline-run guard, UNLESS the active run is a real run that reaches a winning
`succeeded` terminal write and cancels the pending auto-run under "A successful run that read a dataset
write cancels that write's pending auto-run" (no write re-armed it since that run's admission snapshot),
in which case it SHALL NOT fire. Waiting on an active run SHALL NOT consume the guard-retry
allowance. Further dataset writes while it waits SHALL continue to coalesce into that same single
pending auto-run.

#### Scenario: A write lands while the pipeline's run is in flight
- **WHEN** a dataset write schedules a debounced auto-run (armed after the in-flight run's admission snapshot, or no
  in-flight run read it) and the debounce comes due while the pipeline's previous run is still in flight
- **THEN** no run is submitted while the previous run is active, and exactly one further run of
  that pipeline is submitted on the first fire attempt (a tick, or the arming instance's queued deadline
  attempt) after the previous run completes

#### Scenario: Several writes during one in-flight run still produce one follow-up run
- **WHEN** several dataset writes land while the pipeline's run is in flight and their debounce
  comes due before it completes
- **THEN** exactly one follow-up run is submitted after the in-flight run completes, not one per
  write

#### Scenario: A write the in-flight run already read does not fire after it succeeds
- **WHEN** a dataset write arms P's auto-run before a manual real run of P takes its admission snapshot, the debounce
  comes due while that run is in flight, and the run then succeeds with no further write
- **THEN** no run is submitted while the run is active, and no `auto-run` run of P is submitted after it completes
