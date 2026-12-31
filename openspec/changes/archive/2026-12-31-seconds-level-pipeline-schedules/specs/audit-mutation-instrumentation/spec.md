## MODIFIED Requirements

### Requirement: Every resource mutation writes exactly one audit event
Creating, updating, or deleting a dashboard, panel, pipeline (including step/run submission), data
source, or data type SHALL write exactly one audit event carrying a `<resource>.<verb>` action
(e.g. `dashboard.create`, `panel.delete`, `pipeline.run.submit`), the affected `resource_type`, and
`resource_id`. A run started by a live schedule SHALL write none (owner decision, HEL-2258); setting, changing or automatically
slowing that schedule SHALL write one.

#### Scenario: Creating a dashboard writes one audit row
- **WHEN** a dashboard is created via the API
- **THEN** exactly one audit event is written with action `dashboard.create`, `resource_type`
  `dashboard`, and `resource_id` set to the new dashboard's id

#### Scenario: Deleting a panel writes one audit row
- **WHEN** a panel is deleted via the API
- **THEN** exactly one audit event is written with action `panel.delete`, `resource_type` `panel`,
  and `resource_id` set to the deleted panel's id

#### Scenario: Submitting a pipeline run writes one audit row
- **WHEN** a pipeline run is submitted via the API
- **THEN** exactly one audit event is written with action `pipeline.run.submit`, `resource_type`
  `pipeline`, and `resource_id` set to the pipeline's id

#### Scenario: A live run writes no audit row
- **WHEN** a live schedule starts a run
- **THEN** no `pipeline.run.submit` event is written
