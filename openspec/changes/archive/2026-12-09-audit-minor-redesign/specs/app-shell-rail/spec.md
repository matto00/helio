## MODIFIED Requirements

### Requirement: Context list content follows the section
The context list SHALL show: on dashboard routes, the dashboard filter and folders (see `dashboard-folders`); on
Data Pipelines routes, a Recent group and a Scheduled group of scheduled pipelines with their next run; on Data
Sources routes, a Recent group and a Scheduled group of sources that feed a scheduled pipeline, each with the soonest
next run among those pipelines (both from one `GET /api/pipeline-schedules` request, see
`pipeline-schedule-list-api`); on Assistant routes, the existing conversation list; on Home, Connectors, Settings and
review routes, no context list (rail only, without changing the saved collapsed state). Recent groups SHALL come from
the existing recent-visits history, show at most 8 items, and offer the section's add action. The "View all" link to the section overview SHALL show only while a
detail page of the section is open; on the overview itself it is hidden, since the rail already leads there. The Sources and Pipelines lists SHALL NOT list every item of the section.

#### Scenario: Pipelines list no longer duplicates the table
- **WHEN** a user with 30 pipelines, 2 of them recently visited, opens `/pipelines`
- **THEN** the context list shows those 2 under Recent and no list of all 30 pipelines

#### Scenario: Scheduled pipelines show their next run
- **WHEN** the user owns a pipeline with an enabled schedule whose next run is 14:00
- **THEN** the Pipelines context list shows it under Scheduled with its next run time in mono type

#### Scenario: Sources show the soonest scheduled run
- **WHEN** a source feeds two of the user's scheduled pipelines, next running at 14:00 and 09:00
- **THEN** the Sources context list shows that source once under Scheduled with 09:00 and the pipeline running then

#### Scenario: Home has no context list
- **WHEN** the user opens `/home` with the context list expanded
- **THEN** no context list renders, and returning to `/dashboards` shows it expanded again
