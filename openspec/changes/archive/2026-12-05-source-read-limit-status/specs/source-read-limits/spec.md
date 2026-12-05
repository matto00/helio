## MODIFIED Requirements

### Requirement: A REST source may declare its own response body limit

A `rest_api` source config SHALL accept an optional integer `maxResponseBytes`. When present, it bounds the bytes of
each 2xx response body (each page, when paging) read for that source at every read path (run, create, infer, test,
preview, sample). When absent, the limit SHALL be the server's existing per-response limit (Pekko
`max-to-strict-bytes`, 8 MiB by default), unchanged.

The hard ceiling SHALL be a fixed code constant chosen from a recorded heap measurement of the worst case (a body at the
ceiling parsed into rows at the 25,000-row ceiling). A body over the source's limit SHALL fail the read with a curated
message that names the limit in force in bytes and `maxResponseBytes`, and says how to raise it (up to the ceiling) or,
when the limit is already the ceiling, to narrow the response. The message SHALL carry no response body, header or
credential.

#### Scenario: A large single document is read when the source opts in
- **WHEN** a REST source with `maxResponseBytes` at the ceiling and `rowCap: 25000` reads a single ~14.6 MB JSON document
  of 11,000 rows
- **THEN** the run reads all 11,000 rows and reports no truncation

#### Scenario: A source that does not opt in keeps the default limit
- **WHEN** a REST source with no `maxResponseBytes` receives a 9 MiB 2xx body
- **THEN** the read fails with the curated body-limit message naming the 8 MiB limit in bytes and telling the user to
  raise `maxResponseBytes`, not the bare "Request failed"

#### Scenario: A body over a limit already at the ceiling
- **WHEN** a REST source with `maxResponseBytes` at the ceiling receives a larger 2xx body
- **THEN** the read fails with the curated body-limit message saying the limit is at its ceiling and to narrow the
  response

#### Scenario: A body limit over the ceiling is refused
- **WHEN** a client creates a REST source with `maxResponseBytes` one byte over the ceiling
- **THEN** the response is `400` naming `maxResponseBytes` and the ceiling

## ADDED Requirements

### Requirement: A read-limit refusal answers one status on every source-reading route

A source read refused by a read limit SHALL answer the same status, with its curated message, on every HTTP route that
reads a source and fails on a read error: `GET /api/data-sources/:id/sample`, `GET /api/sources/:id/preview`,
`POST /api/sources/:id/refresh`, `POST /api/sources/infer` (REST and SQL), `POST /api/pipelines/analyze-proposal`, a
pipeline dry run, `GET /api/pipelines/:id/steps/:stepId/preview`, `POST /api/pipelines/:id/preview`, and every route
that runs a pipeline synchronously and reports its failure: `POST /api/pipelines/:id/run`, the pipeline hook trigger,
`POST /api/pipelines/apply-proposal` and `POST /api/proposals/apply` (when the applied pipeline's run fails on a read),
and a draft save that requests a run (whose `200` body reports the run's `code` and, for a busy refusal,
`retryAfterSeconds`).
A configuration or data limit refusal (a stored `rowCap` or `maxResponseBytes` outside the allowed range, a body over
the body limit, too many JSON values, a body too dense to read, the `maxRequests` cap, the paging time budget, a SQL
batch, row or read-budget refusal) SHALL answer `422`, because it reflects the caller's configuration and data, not an
upstream failure. A busy refusal (the instance's read pool, or the account's concurrent-read slots, still full after
the bounded wait) SHALL answer `503` with a `Retry-After` header, because it is temporary server capacity that a retry
can clear (owner ruling 2026-12-05). The curated message text SHALL be unchanged by this mapping. A failure that is not a
read-limit refusal (an upstream HTTP error, an unreachable host, an unparseable body, the SQL whole-read deadline)
SHALL keep the status it answers today. A run records the curated message in its error log. Routes that do not fail
on a read error keep their shape, with the curated message in it: create and config edit (`fetchError` in the success
envelope), the connection test (`error` in its `200` body), the inline-root schema dry run of pipeline create, proposal
validate, proposal apply and the patch-set pipeline-create resolver (`fetchError`, and the existing `400` naming the unreadable root when an Output's field
mapping depends on it), and the create-time schema fetch of an inline `rest_api` or `sql` root on both proposal apply
routes, which keeps its `201` blocked run with the curated message in `blockedReason`.

#### Scenario: A stored out-of-range body limit answers 422 on source preview
- **WHEN** a REST source's stored `maxResponseBytes` is outside the allowed range and a client requests its source
  preview
- **THEN** the response is `422` with the message naming `maxResponseBytes` and the allowed range, not `502`

#### Scenario: The same limit refusal answers 422 on the sample and on step preview
- **WHEN** a REST source's stored `rowCap` is outside the allowed range and a client requests its sample, and a step
  preview of a pipeline rooted on it
- **THEN** both answer `422` with the same message naming the source and the allowed range

#### Scenario: Infer, refresh and source preview answer 422 for a body over the limit
- **WHEN** a REST schema inference, a schema refresh or a source preview reads a 2xx body over the source's body limit
- **THEN** each answers `422` with the curated body-limit message, not `502`

#### Scenario: A busy refusal answers 503 with Retry-After
- **WHEN** a source read on any of these routes is refused by the per-account slot cap or a full instance read pool
- **THEN** the response is `503` with a `Retry-After` header and the unchanged busy message

#### Scenario: A secondary source refused by a limit during a step preview
- **WHEN** a step preview's join, union or lookup step reads a secondary source that is refused by a limit
- **THEN** the response is `422` (or `503` for a busy refusal) and its message contains the curated limit message

#### Scenario: An upstream failure keeps 502
- **WHEN** the sample or a schema inference reads a REST source whose upstream answers `500`
- **THEN** the response is still `502`

#### Scenario: A draft save whose run is refused as busy
- **WHEN** a draft save requests a run and that run's source read is refused by the per-account slot cap
- **THEN** the save answers `200` with `run.started` false, `run.code` `503`, `run.retryAfterSeconds` set, and the busy
  message as `run.reason`, never `500`

### Requirement: The maxRequests refusal reaches every read path curated

A paged read stopped by its `maxRequests` cap while more pages remain SHALL be a read-limit refusal: its curated message
(which names `maxRequests`, its ceiling and how to raise it) SHALL reach a run's error log, a dry run, a step preview,
an Output preview and the sample named for its source, never replaced by "Pipeline execution failed".

#### Scenario: A step preview shows the maxRequests message
- **WHEN** a step preview reads a paged REST root whose pages outnumber its `maxRequests`
- **THEN** the response is `422` and its message names the source and tells the user to raise `maxRequests`
