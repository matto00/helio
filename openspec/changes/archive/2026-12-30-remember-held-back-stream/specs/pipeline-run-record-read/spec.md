## ADDED Requirements

### Requirement: The latest-run answer also names the latest finished runs
`GET /api/pipelines/:id/runs/latest` SHALL, beside the newest run, carry `finishedRuns`: the pipeline's newest succeeded run and its newest finished
run (succeeded, failed or dry), both by completion, each with run id, status and age in milliseconds, listed once when they are the same run, and
empty when none has finished. They SHALL be the runs the shared event stream starts with. Access and the existing fields SHALL be unchanged: the owner and any grantee
of the pipeline are admitted, and every other caller SHALL get the same `404` as for an unknown pipeline.

#### Scenario: A success behind a later run
- **WHEN** a run succeeded and a later run failed, was a dry run, is still in progress, or overlapped it and ended later
- **THEN** `finishedRuns` contains the succeeded run

#### Scenario: Nothing has finished
- **WHEN** the pipeline's only run is still in progress
- **THEN** the answer is `200` with that run and an empty `finishedRuns`

#### Scenario: No access
- **WHEN** a signed-in user without a grant asks for the latest run
- **THEN** the answer is the same `404` as for a pipeline that does not exist, with no run named
