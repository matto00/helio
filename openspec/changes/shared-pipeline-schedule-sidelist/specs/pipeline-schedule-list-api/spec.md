## ADDED Requirements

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
