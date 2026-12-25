## ADDED Requirements

### Requirement: An accepted webhook delivery schedules an auto-run
After a webhook delivery commits, the system SHALL schedule an auto-run, under the same verdict as a dataset row write, for
every pipeline that reads the source. The `webhook` kind SHALL be classed as a local source, and its stored row count
SHALL serve as the row estimate of a pipeline that has never run, as a dataset's does. A scheduling failure SHALL NOT fail the
delivery, and the delivery's answer SHALL NOT mention pipelines or denials, because its sender is not a Helio user. A
refused or failed delivery SHALL schedule nothing. A delivery whose scheduling did not complete, because it failed or the
instance stopped, SHALL be scheduled again by a later scheduler tick of any instance, until it is 10 minutes old.

#### Scenario: A delivery refreshes a downstream pipeline
- **WHEN** a delivery commits to a source read by a pipeline whose verdict is `autoRunnable` and which has not auto-run in the last minute
- **THEN** one run is submitted as the pipeline's owner after the debounce window, and several deliveries in the window coalesce into one

#### Scenario: A denied pipeline is not disclosed
- **WHEN** a pipeline that reads the source is not `autoRunnable`
- **THEN** no run is scheduled and the sender's answer holds only the row count and the time

#### Scenario: The instance stops right after a delivery commits
- **WHEN** a sender's last delivery is stored but its scheduling never happens
- **THEN** a later scheduler tick schedules it, and a run reads that delivery

### Requirement: Steady deliveries neither starve nor flood pipelines
A delivery SHALL NOT move a pending auto-run that no instance has claimed. A delivery SHALL NOT schedule an auto-run of a
pipeline to be due less than 60 seconds (configurable) after that pipeline's previous auto-run was claimed or started, nor less than 15
seconds from another delivery-scheduled auto-run of the same owner. Deliveries SHALL therefore schedule at most 4 of an owner's runs in any 60
seconds, however many pipelines and sources the owner has, and a run the guard refused SHALL be scheduled again under the same spacing, no
earlier than its Retry-After. With N pipelines of the owner that read webhook sources, the run for a
committed delivery SHALL be due at most `60 + 30 x (N - 1)` seconds after it is scheduled, however often deliveries arrive; an active run of the same
pipeline and the pipeline-run guard MAY delay it further, as for any auto-run. A delivery that commits after a
pending run was claimed SHALL leave a new pending run, so that the last delivery is read by a run that starts after it, unless the
verdict denies the pipeline or the guard's retry limit drops the run, as today.

#### Scenario: A sender posts every two seconds
- **WHEN** a delivery commits every 2 seconds for five minutes to a source read by one auto-runnable pipeline
- **THEN** the first run is due 5 seconds after the first delivery, later runs are due 60 seconds apart, and the rows of the last delivery are read by a run

#### Scenario: One source feeds ten pipelines
- **WHEN** a delivery commits every 2 seconds to a source read by ten auto-runnable pipelines of one owner
- **THEN** at most 4 of them are scheduled in any 60 seconds, each of the ten runs at least once in every 330 seconds, and a manual run by the owner is admitted

#### Scenario: Refused runs do not pile up
- **WHEN** twelve pipelines of one owner are fed every 2 seconds, the run guard refuses the owner's runs for three minutes, and then stops refusing
- **THEN** from the second full rate window after that, delivery-scheduled runs again take at most 4 of the owner's 10 runs per window

#### Scenario: A delivery during the claimed run
- **WHEN** a delivery commits after a pending run was claimed, before or after that run's record exists
- **THEN** a further run is pending, due at the later of the debounce window and 60 seconds after the claimed run, and it reads that delivery

### Requirement: Dataset writes keep their debounce beside deliveries
A dataset write SHALL make the pending auto-run due one debounce window after the write, or keep a later due time that another
dataset write or a guard rejection set, exactly as before; a due time set by a delivery SHALL NOT delay it. On a pipeline that reads both a dataset and a webhook source, steady dataset writes MAY
keep pushing the pending run, as they do without deliveries. The one exception: when a delivery lands after a dataset write's run was claimed and before its
record exists, and that run is then handed back or refused, the retry is due under the delivery rules.

#### Scenario: A dataset write after a guard rejection
- **WHEN** a delivery's run was refused by the run guard and set due after its Retry-After, and a dataset the pipeline also reads is then written
- **THEN** the run stays due no earlier than the Retry-After, as without deliveries

#### Scenario: A dataset write on a pipeline with a delivery pending
- **WHEN** a delivery's run is pending 55 seconds ahead and a dataset the pipeline also reads is written
- **THEN** the run is due 5 seconds after that write and is submitted at that time without waiting for a scheduler tick

#### Scenario: Dataset writes alone are unchanged
- **WHEN** a dataset is written every 2 seconds and no webhook source is involved
- **THEN** the pending run is pushed forward by each write, exactly as before
