# pipeline-run-record-read Specification

## Purpose
Lets a caller read one persisted pipeline run record by its id, with the same access rule and record shape as the pipeline's run history, without loading the whole history.

## Requirements

### Requirement: One persisted run record is readable by id

The backend SHALL serve `GET /api/pipelines/:id/run-history/:runId`, returning the single persisted run record whose id is `runId` and whose pipeline is `:id`. The body SHALL be exactly the record `GET /api/pipelines/:id/run-history` returns for that run (same fields, same values, including `assertions` and `truncation`, where `truncation.pagingStops` is absent when not recorded and `[]` when recorded empty). Access SHALL be the run-history rule: the pipeline's owner and its editor and viewer grantees are admitted. The read SHALL load only that run's row and that run's assertions, never the pipeline's other runs.

#### Scenario: Owner reads a run record by id
- **WHEN** the owner requests a run of their pipeline by id
- **THEN** the response is `200` with a body equal to that run's entry in the pipeline's run history

#### Scenario: A grantee reads a run record by id
- **WHEN** an editor or viewer grantee of the pipeline requests one of its runs by id
- **THEN** the response is `200` with the same body the owner gets

#### Scenario: The truncation absent-vs-empty rule is preserved
- **WHEN** the run's record has recorded paging stops, recorded none, or recorded no truncation at all
- **THEN** the by-id body carries the stops unchanged, `pagingStops: []`, or no `truncation` key respectively, exactly as run history does

### Requirement: Every not-readable case is the same 404

A caller with no access to the pipeline, an unknown pipeline id, an unknown run id, a malformed run id, and a run id that belongs to a different pipeline SHALL all receive `404` with one identical body, so the response never reveals whether a pipeline or run exists. The access check SHALL run before any run lookup.

#### Scenario: Stranger and unknown run are indistinguishable
- **WHEN** a stranger requests an existing run of someone else's pipeline, and the owner requests an unknown run id
- **THEN** both responses are `404` with byte-identical bodies

#### Scenario: A run of another pipeline is not readable through this pipeline
- **WHEN** the owner of pipelines A and B requests a run of B under A's path
- **THEN** the response is the same `404`

#### Scenario: A malformed run id is the same 404
- **WHEN** the run id segment is not a valid run id
- **THEN** the response is the same `404`, never a `400` or `500`
