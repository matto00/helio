## MODIFIED Requirements

### Requirement: Server-only steps use the draft-preview transport
While a draft exists, steps the client cannot evaluate SHALL be computed through `POST /api/pipelines/:id/draft-preview`, debounced and single-flight, honouring its `429` with `Retry-After`, never exceeding the draft-preview limiter, and never calling a run endpoint. While a request is in flight or queued the affected steps SHALL show pending with their previous frame visible and marked stale. With no draft, no draft-preview request SHALL be sent, except for steps that read a source billed per read once its sample is loaded (see `billed-source-reads`).

#### Scenario: Server-only edit
- **WHEN** a user edits a step of a server-only kind repeatedly for three seconds
- **THEN** the step shows pending, then its server-computed count; the number of draft-preview requests stays within the scheduler's pacing bound and no run request is sent
