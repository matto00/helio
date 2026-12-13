## ADDED Requirements

### Requirement: Shared pipeline schedules in the pipelines side list
The pipelines side list SHALL load schedules with `GET /api/pipeline-schedules?include=shared` (one request,
whatever the number of pipelines) and SHALL show a shared pipeline's next run with the same "next <time>" meta an
owned pipeline shows. The side list SHALL offer no control that writes a schedule, for owned or shared rows; schedule
writes stay on the owner's pipeline detail page (a grantee sees the read-only chip there). The sources side list SHALL
be unchanged.

#### Scenario: Grantee sees the next run of a shared pipeline
- **WHEN** a grantee opens the pipelines side list and a pipeline shared with them has an enabled schedule with a next run
- **THEN** that row shows "next <time>" exactly as an owned scheduled row does, alongside its "Shared" marker

#### Scenario: No schedule write from the side list
- **WHEN** a grantee interacts with a shared row in the side list (row link, "Move to…", drag)
- **THEN** no request to `PUT` or `DELETE /api/pipelines/:id/schedule` is reachable, and the detail page the row opens
  shows the schedule read-only

#### Scenario: Revoked grant
- **WHEN** the grant is revoked and the side list reloads
- **THEN** neither the row nor its next-run meta is shown
