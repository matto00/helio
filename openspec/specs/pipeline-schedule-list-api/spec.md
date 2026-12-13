# pipeline-schedule-list-api Specification

## Purpose
List the caller's scheduled pipelines, and the sources that feed them, in one request so the shell can show scheduled
items and their next run without one request per pipeline or per source.

## Requirements

### Requirement: List the caller's enabled pipeline schedules
`GET /api/pipeline-schedules` SHALL return `items: [{pipelineId, pipelineName, kind, expression, timezone, nextRunAt,
lastRunAt}]` for every enabled schedule on a pipeline the caller owns (the same ownership rule as
`GET /api/pipelines/:id/schedule`), ordered by `nextRunAt` ascending with nulls last, then pipeline name. Disabled
schedules and other users' schedules SHALL NOT appear. The response SHALL be produced without a database query per
pipeline or per source.

#### Scenario: Only the caller's enabled schedules
- **WHEN** the caller owns pipelines P1 (enabled schedule) and P2 (disabled), and another user owns P3 (enabled)
- **THEN** `items` lists only P1

#### Scenario: Empty list
- **WHEN** the caller has no schedules
- **THEN** the response is 200 with `items: []` and `sources: []`

### Requirement: Sources feeding a scheduled pipeline, with the soonest run
The same response SHALL include `sources: [{sourceId, sourceName, nextRunAt, pipelineId, pipelineName}]`: one entry per
distinct data source that is a root of at least one pipeline listed in `items` and that the caller can access, carrying
the earliest non-null `nextRunAt` among those pipelines and that pipeline's id and name (`nextRunAt` is null only when every feeding
pipeline's `nextRunAt` is null; ties broken by pipeline name). Entries SHALL be ordered like `items`. A null
`nextRunAt` SHALL be omitted from the entry on the wire, and the response schema SHALL accept an entry without it.

#### Scenario: A source feeding several scheduled pipelines shows the soonest run
- **WHEN** source S is a root of the caller's scheduled pipelines A (next 14:00) and B (next 09:00)
- **THEN** `sources` contains S exactly once, with `nextRunAt` 09:00 and pipeline B

#### Scenario: A source feeding only disabled schedules is absent
- **WHEN** source T feeds only a pipeline whose schedule is disabled
- **THEN** `sources` does not contain T

#### Scenario: A source with no next run validates without nextRunAt
- **WHEN** every pipeline feeding source S has a null `nextRunAt`
- **THEN** S's entry carries no `nextRunAt` key and the response validates against `pipeline-schedule-list-response.schema.json`

### Requirement: Shared schedules on request
`GET /api/pipeline-schedules?include=shared` SHALL return, in `items`, every enabled schedule the default mode returns
plus the enabled schedule of every pipeline on which the caller holds a live named `editor` or `viewer` grant, each
item carrying `accessRole` (`owner`, `editor` or `viewer`), all ordered by `nextRunAt` ascending with nulls last, then
pipeline name. `sources` SHALL be identical to the default mode's (owner-scoped). Any `include` value other than
`shared` SHALL be `400`. Without `include` the response SHALL be unchanged and its items SHALL carry no `accessRole`.

#### Scenario: A viewer grantee sees the shared pipeline's schedule
- **WHEN** user A owns pipeline P with an enabled schedule and grants user B `viewer` on P, and B calls
  `GET /api/pipeline-schedules?include=shared`
- **THEN** `items` contains P with A's schedule fields and `accessRole: "viewer"`, and `sources` contains none of A's
  data sources

#### Scenario: Default mode is unchanged
- **WHEN** B calls `GET /api/pipeline-schedules` without `include`
- **THEN** `items` does not contain P and no item carries `accessRole`

#### Scenario: Revoked grant drops the schedule
- **WHEN** A revokes B's grant on P and B calls `GET /api/pipeline-schedules?include=shared`
- **THEN** `items` does not contain P, on a database connection that enforces row-level security

#### Scenario: A stranger sees nothing
- **WHEN** user C holds no grant on P and calls `GET /api/pipeline-schedules?include=shared`
- **THEN** `items` does not contain P

#### Scenario: Unknown include value
- **WHEN** a caller sends `include=all`
- **THEN** the response is `400`

### Requirement: Bounded statement count for shared schedules
The `include=shared` read SHALL execute a number of JDBC statements that does not depend on the number of pipelines
shared with the caller. The access decision (which shared pipelines the caller may see) SHALL be made on the caller's
row-level-security context; any privileged read SHALL be restricted to exactly the pipeline ids that decision returned
in the same request.

#### Scenario: Many shared pipelines
- **WHEN** 50 scheduled pipelines are shared with the caller, versus 1
- **THEN** the counted statement total of `GET /api/pipeline-schedules?include=shared` is the same for both
