## ADDED Requirements

### Requirement: The rows source reads keep are bounded per instance

Every engine source load (a pipeline run's roots, a join/union/lookup secondary, a dry run, a step or Output preview,
the source sample, and SQL refresh, preview and infer) SHALL reserve the estimated heap of the rows it keeps from one
per-instance source rows pool whose capacity is defined in `SourceReadLimits` and stated, with the other per-instance
read bounds, against the 1,536 MB production heap. A loader unit (a run's whole root set, or one other load) SHALL
reserve an up-front claim in one acquisition while it holds nothing from the pool; that SHALL be the only acquisition
that waits. A load whose estimate grows past its unit's claim SHALL ask for the difference without waiting, before it
keeps the row that would pass it, and SHALL fail at once with the busy refusal when it does not fit. A CSV, text, PDF or
dataset load SHALL read its raw input before its unit's claim and SHALL fold that input's estimate into the claim, so
it waits like any other claim, unless its estimate alone exceeds the pool's capacity, when it SHALL fail at once. A
load awaited by an HTTP request SHALL wait less than the server's request timeout, so its busy refusal reaches the
client. A root of a run whose roots claim more than the pool together SHALL start only with its whole claim free or when no
sibling root is running, SHALL wait for a sibling inside its unit otherwise (bounded by the request's claim budget for a
request-bound run, refused busy past it, and unbounded for a background run, which waits for its sibling's own read
deadline), and a smaller waiting root whose whole claim fits SHALL start ahead of a larger one that does not. No acquisition SHALL wait while its unit
holds pool capacity, so concurrent loads can never wait on each other in a cycle. A claim that fits the free capacity
SHALL be granted at once, even while a larger claim waits, until that larger claim has waited past a fairness
threshold of 10 s (the request bound); after that, new claims SHALL queue behind it, so a small request-bound claim
that is still queued at its own 10 s bound is refused busy (an accepted busy mode), and a waiter that leaves the queue
SHALL cause the claims it blocked to be re-checked at once. A claim that does not fit SHALL wait a bounded time and SHALL
then fail the load with a curated busy message that names
the pool's limit and carries no value, query or response body. That refusal SHALL be a busy refusal on every route
that reads a source, for every source kind. A run SHALL hold its roots' reservations until its walk starts; a
secondary source's reservation SHALL be held until the step that consumes it completes; every other load SHALL hold
its reservation until the load returns. A unit that fails, is refused or is abandoned SHALL release everything it
holds exactly once, including a grant that arrives after it ended and a release reported by a load that finishes after
it closed. Loads whose rows fit the pool SHALL return exactly the rows they return today.

#### Scenario: Many concurrent SQL reads do not run the server out of memory

- **WHEN** more large SQL reads run at once on one instance than the pool can hold
- **THEN** the reads whose claims fit proceed, the others wait holding nothing, and a read still unable to fit after the
  bounded wait fails with the busy message naming the pool's limit
- **AND** the server does not run out of memory

#### Scenario: Concurrent growing reads never deadlock

- **WHEN** two or more admitted reads each grow past their claims while the pool is full
- **THEN** each either is granted at once or fails at once with the busy message; none waits while holding capacity
- **AND** no read stalls until the wait bound

#### Scenario: A run cannot block on its own roots

- **WHEN** a run's roots together need more than the free capacity
- **THEN** the run either is admitted with one claim for all of its roots, or fails with the busy message; it never
  holds one root's rows while waiting for another root's claim

#### Scenario: A small read is not queued behind a large one that has just started waiting

- **WHEN** a large claim has waited less than the fairness threshold and a small claim fits the free capacity
- **THEN** the small claim is granted at once

#### Scenario: A large claim that has waited past the fairness threshold is not starved

- **WHEN** a large claim has waited past the fairness threshold (10 s) and small claims keep arriving
- **THEN** each new small claim queues behind it, a release that frees less than the large claim needs grants none of
  them, and they are granted only after the large claim is granted or leaves (and the moment it leaves, by timeout or
  cancel, they are re-checked); a small request-bound claim still queued at its own 10 s bound is refused with the
  curated busy message (the accepted sixth busy mode)

#### Scenario: A synchronous route's busy refusal reaches the client

- **WHEN** a request-bound load (for example the source sample) cannot be admitted because the pool stays full
- **THEN** the client receives `503` with `Retry-After` and the curated busy message before the server's request
  timeout, not the server's generic timeout response

#### Scenario: Reservations are released when the rows are taken over

- **WHEN** a pipeline run has loaded every root, or a join, union or lookup step that read a secondary source completes
- **THEN** the roots' reservations are released as the walk starts, and the secondary's when its step completes, and
  none is held after the run ends, whatever its outcome

#### Scenario: A run whose large roots must run one after the other fails busy when the first outlasts the claim budget

- **WHEN** a request-bound run's roots claim more than the pool together (two 25,000-row SQL roots, for example), so its
  second large root waits inside the run for the first, and the first reads for longer than the request's claim budget
  (10 s) on an otherwise idle instance
- **THEN** the run is refused with the curated busy message (503 with `Retry-After`) when the budget passes, before the
  server's request timeout; a background run (scheduler, auto-run, Output backfill) waits for its slow root, bounded
  only by that root's own read deadline; and a smaller root of the same run whose whole claim fits never waits behind a large root

#### Scenario: Realistic concurrent workloads keep working

- **WHEN** one of the realistic concurrent workloads stated in the change's measurements runs
- **THEN** every load in it succeeds with the rows it returns today

## MODIFIED Requirements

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
upstream failure. A busy refusal (the instance's read pool, the instance's source rows pool, or the account's
concurrent-read slots, still full after the bounded wait or, for the source rows pool, full when a load grows past its
claim) SHALL answer `503` with a `Retry-After` header, because it is temporary server capacity that a retry can clear
(owner ruling 2026-12-05). The curated message text SHALL be unchanged by this mapping. A failure that is not a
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
- **WHEN** a source read on any of these routes is refused by the per-account slot cap, a full instance read pool or a
  full source rows pool
- **THEN** the response is `503` with a `Retry-After` header and the unchanged busy message

#### Scenario: A source rows pool refusal of a CSV or dataset load answers 503
- **WHEN** a sample or a run of a CSV or dataset source is refused because the source rows pool stayed full
- **THEN** the sample answers `503` with `Retry-After` and the busy message naming the pool's limit, and the run records
  that message, never the generic failure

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
