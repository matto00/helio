## MODIFIED Requirements

### Requirement: A scheduler-triggered mutation is recorded with source `system`
When a mutation is produced by an unattended, system-triggered process (e.g. a cron-fired scheduled
pipeline run) rather than a live request credential, the resulting audit event SHALL carry
`source=system`, not `ui`.

#### Scenario: A cron-fired pipeline run records system, not ui
- **WHEN** a pipeline run is submitted by the scheduler (not a live API request, and not for a live schedule, whose runs are not audited) for a pipeline
  with an active schedule
- **THEN** the resulting `pipeline.run.submit` audit event has `source=system`
