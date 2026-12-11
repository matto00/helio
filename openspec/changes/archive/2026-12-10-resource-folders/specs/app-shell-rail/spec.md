## MODIFIED Requirements

### Requirement: Context list content follows the section
The context list SHALL show: on dashboard routes, the dashboard filter and folders (see `dashboard-folders`); on
Data Pipelines routes and on Data Sources routes, a filter and every pipeline (respectively every source) the user
owns, grouped by the user's folders of that kind followed by an "Unfiled" group, with the same folder controls as the
dashboards list (see `resource-folders`); a pipeline with an enabled schedule SHALL show its next run on its row in
mono type, and a source that feeds a scheduled pipeline SHALL show the soonest next run among those pipelines (both
from one `GET /api/pipeline-schedules` request, see `pipeline-schedule-list-api`); on Assistant routes, the existing
conversation list; on Home, Connectors, Settings and review routes, no context list (rail only, without changing the
saved collapsed state). The Sources and Pipelines lists SHALL offer the section's add action. The "View all" link to
the section overview SHALL show only while a detail page of the section is open; on the overview itself it is hidden,
since the rail already leads there.

#### Scenario: The pipelines list shows every pipeline by folder
- **WHEN** a user with 30 pipelines, 3 of them filed in "Finance", opens `/pipelines`
- **THEN** the context list shows "Finance" holding those 3 and an "Unfiled" group holding the other 27

#### Scenario: Move a pipeline from its context-list row by keyboard
- **WHEN** a user with a folder "Finance" focuses a pipeline row's actions menu in the context list, opens it with the
  keyboard, chooses "Move to…" and activates "Finance"
- **THEN** the pipeline is listed under "Finance" in the context list and on the overview table, and the move survives
  a reload

#### Scenario: Pipelines list no longer duplicates the table
- **WHEN** a user opens `/pipelines`
- **THEN** each context-list row shows only the pipeline's name (and its next run when scheduled), never the overview
  table's other columns

#### Scenario: Scheduled pipelines show their next run
- **WHEN** the user owns a pipeline with an enabled schedule whose next run is 14:00
- **THEN** that pipeline's row in the Pipelines context list shows its next run time in mono type

#### Scenario: Sources show the soonest scheduled run
- **WHEN** a source feeds two of the user's scheduled pipelines, next running at 14:00 and 09:00
- **THEN** that source's row in the Sources context list shows 09:00 and the pipeline running then

#### Scenario: Home has no context list
- **WHEN** the user opens `/home` with the context list expanded
- **THEN** no context list renders, and returning to `/dashboards` shows it expanded again

#### Scenario: Connectors still has no context list
- **WHEN** the user opens `/connectors`
- **THEN** no context list renders; connector folders appear on the Connectors page only

### Requirement: Delete lives on the overview rows
Pipelines and sources SHALL be deletable from their overview tables: the Data Pipelines and Data Sources
overview tables SHALL offer Delete as a row action on every row, and the detail pages SHALL NOT offer it (owner
ruling 2026-10-14). The action SHALL be reachable by keyboard and named with the item (for example "Delete Sales
Pipeline"), and SHALL sit behind the same confirmation the sidebar rows had. A pipeline delete SHALL warn that panels
bound to its Outputs will stop working. A source delete SHALL show the server's reference warning and, on a refused
delete, the conflict notice. A successful delete SHALL leave the user on the overview with the row gone; a refused one
SHALL leave the row in place and say why.

#### Scenario: Delete a pipeline from the overview
- **WHEN** the user opens `/pipelines`, chooses Delete on a row and confirms
- **THEN** the pipeline is deleted, the row disappears and the browser stays on `/pipelines`

#### Scenario: Refused source delete shows the conflict notice
- **WHEN** the user deletes a source still referenced by a pipeline from `/sources` and the server answers 409
- **THEN** the conflict notice renders on the overview and the source row remains

#### Scenario: Detail pages offer no Delete
- **WHEN** the user opens `/pipelines/:id` or `/sources/:id`
- **THEN** the header actions contain no Delete item
