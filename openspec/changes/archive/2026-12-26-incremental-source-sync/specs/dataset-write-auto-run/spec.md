## MODIFIED Requirements

### Requirement: An accepted webhook delivery schedules an auto-run
After a webhook delivery commits, the system SHALL schedule an auto-run, under the same verdict as a dataset row write, for
every pipeline that reads the source. The `webhook` kind SHALL be classed as a local source, and its stored row count
SHALL serve as the row estimate of a pipeline that has never run, as a dataset's does. A scheduling failure SHALL NOT fail the
delivery, and the delivery's answer SHALL NOT mention pipelines or denials, because its sender is not a Helio user. A
refused or failed delivery SHALL schedule nothing, and neither SHALL a delivery of no rows to a source in `incremental` mode,
which changes no rows. A delivery whose scheduling did not complete, because it failed or the
instance stopped, SHALL be scheduled again by a later scheduler tick of any instance, until it is 10 minutes old. Scheduling a
delivery SHALL also count for every earlier delivery of its source that is still unscheduled, because the run it schedules reads the
rows the source then holds (in `incremental` mode, those of many deliveries).

#### Scenario: An empty delivery that adds nothing
- **WHEN** a source in `incremental` mode that a pipeline reads receives an empty array
- **THEN** no run is scheduled

#### Scenario: A delivery refreshes a downstream pipeline
- **WHEN** a delivery commits to a source read by a pipeline whose verdict is `autoRunnable` and which has not auto-run in the last minute
- **THEN** one run is submitted as the pipeline's owner after the debounce window, and several deliveries in the window coalesce into one

#### Scenario: A denied pipeline is not disclosed
- **WHEN** a pipeline that reads the source is not `autoRunnable`
- **THEN** no run is scheduled and the sender's answer holds only the row count and the time

#### Scenario: The instance stops right after a delivery commits
- **WHEN** a sender's last delivery is stored but its scheduling never happens
- **THEN** a later scheduler tick schedules it, and a run reads that delivery

