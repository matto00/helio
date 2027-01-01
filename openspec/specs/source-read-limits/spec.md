# source-read-limits Specification

## Purpose
Defines the per-source read limits a `rest_api` or `sql` source may declare (a row cap and, for REST, a response body
limit), their hard ceilings, how they are validated, and the bound on concurrent large reads, so an operator can raise
a limit where it is safe without any source exceeding a fixed ceiling.

## Requirements

### Requirement: A REST or SQL source may declare its own row cap

A `rest_api` or `sql` source config SHALL accept an optional integer `rowCap`. When present, it is the source's
effective row cap: a pipeline run (dry runs included) reads at most that many rows from the source, and pagination
stops at it. When absent, the effective row cap SHALL be exactly 1000, unchanged from before this capability.

The hard ceiling SHALL be 25,000. `rowCap` SHALL be an integer from 1 to 25,000 inclusive.

#### Scenario: A source with an override returns more than 1000 rows
- **WHEN** a pipeline runs over a REST source with `rowCap: 5000` whose response holds 3,000 rows
- **THEN** the run reads all 3,000 rows and reports no truncation

#### Scenario: A source without an override still caps at exactly 1000
- **WHEN** a pipeline runs over a REST source with no `rowCap` whose response holds 1,500 rows
- **THEN** the run reads exactly 1,000 rows and reports the read as truncated

#### Scenario: A SQL source honours its override
- **WHEN** a pipeline runs over a SQL source with `rowCap: 2000` whose query returns 2,500 rows
- **THEN** the run reads exactly 2,000 rows and reports the read as truncated with a cap of 2,000

### Requirement: An out-of-range limit fails loudly at every write path

A `rowCap` or `maxResponseBytes` outside its allowed range, or of the wrong JSON type, SHALL be rejected with a `400`
whose message names the field and its allowed range. The value SHALL NOT be clamped, rounded, or silently dropped.
This SHALL hold at every path that writes or validates a REST or SQL source config: source create, the source config
edit (`PATCH /api/data-sources/:id` with `config`), REST infer and test, pipeline create with an inline root, pipeline
root writes and dry runs, agent pipeline proposals with inline sources, and the in-app assistant's proposal tool. The
limits of an existing source can be changed through the source config edit, which validates them with the same rules
as create.

#### Scenario: A row cap over the ceiling is refused
- **WHEN** a client creates a REST source with `rowCap: 25001`
- **THEN** the response is `400` naming `rowCap` and the 25,000 ceiling, and no source is written

#### Scenario: A zero or negative row cap is refused
- **WHEN** a client creates a SQL source with `rowCap: 0`
- **THEN** the response is `400` naming `rowCap` and its range

#### Scenario: An inline pipeline root over the ceiling is refused
- **WHEN** a client creates a pipeline whose inline REST root has `rowCap: 100000`
- **THEN** the response is `400` naming `rowCap`, and neither the pipeline nor the source is written

#### Scenario: An edit over the ceiling is refused
- **WHEN** the owner patches an existing REST source with `config: {maxResponseBytes: 16777217}`
- **THEN** the response is `400` naming `maxResponseBytes` and its range, and the stored config is unchanged

#### Scenario: A stored value above the ceiling fails the read loudly
- **WHEN** a stored source config carries a `rowCap` above the current ceiling (written before the ceiling was lowered)
- **THEN** the source is still listed, and a run over it fails with an error naming the source and the ceiling, and
  does not read at a clamped cap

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

### Requirement: An opt-in body is bounded by its JSON value count

When a REST source's effective body limit exceeds the server default, each 2xx body SHALL be checked, before it is
parsed, against a fixed budget of JSON values, using a scan that does not build the parsed document. A body over the
budget SHALL fail the read with an error naming the source and saying the response holds too many JSON values; rows SHALL
NOT be silently dropped. The budget SHALL be a code constant chosen from a recorded heap measurement so every opt-in
worst case stays within the opt-in share of the production heap measured for it. Reads at the default body limit are
bounded by their own requirement below, not by this value budget.

#### Scenario: A dense opt-in body is refused loudly
- **WHEN** a source with a raised `maxResponseBytes` receives a body holding more JSON values than the budget
- **THEN** the read fails naming the source and the value budget, and no rows are produced

#### Scenario: A realistic large document passes
- **WHEN** a source with `maxResponseBytes` at the ceiling receives a ~14.6 MB document of ~11,000 objects
- **THEN** the read succeeds

#### Scenario: Default-limit reads are not scanned
- **WHEN** a source with no `maxResponseBytes` receives a body under 8 MiB holding more JSON values than the opt-in budget
- **THEN** the body is not scanned against the opt-in value budget and is not refused by it (it is bounded only by the default-limit heap estimate below; the title is kept because openspec refuses to drop or rename an existing scenario in a MODIFIED block)

### Requirement: Concurrent large reads are bounded per instance

A REST read whose effective body limit exceeds the server default SHALL hold one of a fixed number of per-instance
large-read permits from before its first request until its rows have been produced or it has failed, across every page
and retry of that read (one permit per read). The permit count SHALL be derived from the recorded
heap measurement so that the permits' worst cases together fit within the share of the production heap measured for
them. A read that cannot obtain a permit within a bounded wait SHALL fail with an error saying the server is busy with
other large reads; it SHALL NOT proceed without a permit. Reads at the default body limit SHALL NOT take a permit.

#### Scenario: Reads beyond the permit count wait, then fail loudly
- **WHEN** more large reads than there are permits are started at once on one instance and none finishes within the
  bounded wait
- **THEN** each read without a permit fails with the busy error, and no more than the permit count are ever reading at
  once

#### Scenario: Default-limit reads are unaffected
- **WHEN** every large-read permit is held
- **THEN** a REST read with no `maxResponseBytes` does not wait for a permit

### Requirement: Limits reach the server from every client

A `rowCap` or `maxResponseBytes` supplied to any helio-mcp tool that creates or edits a REST or SQL source (standalone,
inline pipeline root, proposal, or `update_data_source`) SHALL reach the backend request unchanged; no client SHALL
accept the field and drop it.

#### Scenario: An MCP-created source keeps its row cap
- **WHEN** an agent creates a SQL source through helio-mcp with `rowCap: 5000`
- **THEN** the backend request body carries `rowCap: 5000`

#### Scenario: An MCP edit carries the new row cap
- **WHEN** an agent calls `update_data_source` with `config: {rowCap: 5000}`
- **THEN** the backend PATCH body carries `config.rowCap: 5000`

### Requirement: Effective limits are derived in one place

The effective row cap and body limit of a source SHALL be derived by one shared definition, located with the default
run row cap. No reader of a source (the engine, run-result truncation reporting, persisted run history, create-time
advisories, the source sample) SHALL restate the default cap or ceiling as a literal.

#### Scenario: No new literal
- **WHEN** the backend sources are searched for the literal `1000` used as a row cap
- **THEN** the only definition is the default run row cap constant

### Requirement: A default-limit body is bounded by its estimated parse heap

Each 2xx body of a REST read at the default body limit SHALL be scanned, before it is decoded or parsed, by a scan
that does not build the parsed document, and its parse heap SHALL be estimated from the scan's counts and the body size
using coefficients fitted as an upper bound over recorded measurements. A body whose estimate exceeds the per-read
budget (25% of the production heap, 384 MB of the 1,536 MB heap) SHALL fail the read before parsing with an error
naming the source and saying the response is too dense to read safely; rows SHALL NOT be silently dropped. The budget
SHALL be chosen so that no realistic default-limit body that parses today is refused; the shapes measured SHALL be
recorded.

#### Scenario: A body denser than the budget is refused loudly
- **WHEN** a REST source with no `maxResponseBytes` receives a body whose estimated parse heap exceeds the per-read budget
- **THEN** the read fails before parsing, naming the source and saying the response is too dense, and no rows are produced

#### Scenario: Realistic default-limit bodies still read
- **WHEN** a REST source with no `maxResponseBytes` receives an 8 MiB paged list page, nested objects, wide rows, a
  time-series array, or a large body of long text records
- **THEN** the read succeeds exactly as before this capability

#### Scenario: The densest measured 8 MiB body still reads
- **WHEN** a REST source with no `maxResponseBytes` receives an 8 MiB array of one-digit numbers
- **THEN** the read succeeds, because its measured parse heap is under the per-read budget

### Requirement: Concurrent default-limit reads are bounded per instance

REST reads at the default body limit SHALL reserve each request's body from a per-instance body pool (256 MB) before
the request is issued, weighted by the body limit and reduced to the response's declared length once one is known; and
SHALL draw each 2xx body's estimated parse heap from a per-instance parse pool (384 MB). No pool wait SHALL occur while
a received response body is held unread. Both pools are separate from the large-read permits, so the transient heap of
all concurrent default-limit reads on one instance is bounded by the two pools' capacities together (640 MB). A read
SHALL hold at most one page's reservations at a time and SHALL release them before it issues its next request and when
the work they cover (buffering, parsing, extracting rows) ends, whatever its outcome. When a read is abandoned while
such work is still running, the reservation SHALL stay held until that work ends and SHALL then be released; an
abandoned read SHALL take no new reservation. A reservation that fits the free capacity SHALL be granted at once, even while a larger
reservation waits. A reservation that does not fit SHALL wait a bounded time and then fail the read with the existing
busy error. Opt-in reads SHALL NOT draw from either pool.

Before it reserves from the body pool, each default-limit request SHALL take one of a fixed number (4) of per-principal
slots, where the principal is the owner of the connector the source reads through or, for a bare-URL read, the calling
user. A principal with every slot in use SHALL wait without holding pool capacity and then fail with an error saying
too many REST or BigQuery source reads are running at once for the account that owns the source's connector and to try again once
its other reads finish, so one principal's slow upstream cannot occupy more than its slots' share of the body pool.
Every page and retry of a read takes a slot. No slot SHALL outlive the read that took it, including a read abandoned
while waiting for a slot.

This cap introduces two failures for reads that succeed without it, accepted by the owner: (1) when one owner already
has 4 default-limit requests in flight, a 5th waits a bounded time and fails with the per-account busy error if none of
the 4 finishes within that wait (a run fails when any of its roots fails); (2) a paged read's waits for a slot count
against its 120 s total paging time budget, so paged reads squeezed 4 at a time can exceed it and fail with
"Pagination exceeded its 120 s total time budget after N completed pages". A slot wait SHALL NOT outlast the paging
time budget.

Every read-limit error (the too-dense refusal, the per-account and instance busy errors, the opt-in value budget and
the paging time budget) SHALL reach the user of a run, preview or sample naming the source, including when it occurs on
the second or a later page of a paged read; it SHALL NOT be replaced by a generic failure message.

#### Scenario: A fifth concurrent read of one owner waits, then fails, while another owner proceeds
- **WHEN** one owner has 4 default-limit requests in flight to upstreams that do not answer, and starts a fifth, while a
  different owner starts a read
- **THEN** the other owner's read proceeds immediately, and the fifth read waits and then fails with the per-account
  busy error without taking body-pool capacity

#### Scenario: More roots than the cap against fast upstreams still succeed
- **WHEN** a run of one owner reads 8 default-limit REST roots whose upstreams answer promptly
- **THEN** the run succeeds, the slots being reused as requests finish

#### Scenario: Slot waits past the paging time budget end as a paging time-out
- **WHEN** a paged read's wait for a slot reaches its total paging time budget
- **THEN** the read fails with the paging time-budget error and issues no further request

#### Scenario: A limit error on a later page reaches the run
- **WHEN** a paged default-limit root's second page is refused by the per-account cap or as too dense
- **THEN** the run's error names the source, the page and the limit message, not a generic pipeline failure

#### Scenario: One tenant's slow upstream does not block another tenant
- **WHEN** one principal has all of its slots held by requests to an upstream that has not yet answered
- **THEN** a default-limit read of another principal proceeds immediately, and the first principal's next read waits
  without taking body-pool capacity

#### Scenario: Small reads are not held up by a dense read
- **WHEN** the pool is nearly full and a dense read is waiting for capacity
- **THEN** a small default-limit read whose estimate fits the free capacity proceeds immediately

#### Scenario: The pool's capacity is never exceeded
- **WHEN** many default-limit reads are started at once on one instance
- **THEN** the sum of their granted reservations never exceeds the pool's capacity, and a read that cannot be granted
  within the bounded wait fails with the busy error

#### Scenario: An abandoned read returns its capacity
- **WHEN** a paged default-limit read hits its total time budget while a page is still being read or is waiting for capacity
- **THEN** the read fails, and once its in-flight work ends both pools are back at their full capacity

#### Scenario: Opt-in and default reads are bounded independently
- **WHEN** the large-read permit is held by an opt-in read
- **THEN** a default-limit read still proceeds when its estimate fits the default-read pool

### Requirement: The production container memory matches the heap the limits assume

Every path that deploys the backend SHALL set the same container memory, and it SHALL give the heap the read budgets
were sized against (3 GiB, a 1,536 MB heap at 50%). A check run in CI SHALL fail when a deploy path omits the setting,
when the paths disagree, or when the container memory times the image's heap percentage is not 1,536 MB.

#### Scenario: A deploy path drops the memory setting
- **WHEN** the CD workflow's deploy flags carry no `--memory`
- **THEN** the CI check fails naming the workflow

#### Scenario: The deploy paths disagree
- **WHEN** the CD workflow and the manual deploy script set different container memory
- **THEN** the CI check fails naming both values

#### Scenario: The heap percentage and the memory drift apart
- **WHEN** the container memory or the image's heap percentage changes without the other
- **THEN** the CI check fails naming the resulting heap

### Requirement: A SQL read never buffers an unbounded row or result

A read of a SQL source (PostgreSQL or MySQL), on every path that reads one (a pipeline run or dry run, the source
sample, preview, refresh, schema inference and create), SHALL receive its result in bounded batches and SHALL refuse a
single row, or a single received batch, whose size is over the stated SQL fetch limit before the row or batch that
crosses the limit is allocated in
the server's memory. The refusal SHALL be a curated message that names the limit and states what to change, never a
driver message, a query fragment or a value from the row, and it SHALL be true for the case that triggered it (a
PostgreSQL refusal is per batch of rows, a MySQL refusal per row). A pipeline run, a dry run and the source sample
SHALL also name the source; refresh, preview, schema inference and create SHALL show the same curated message for the
source being edited. The connection the refusal happened on SHALL NOT be reused for a later read, and SHALL be
discarded without reading the rest of the result.

#### Scenario: One oversized value is refused before it is read into memory

- **WHEN** a SQL source's query returns a row holding one `text`, `bytea` or `json` value larger than the stated SQL
  fetch limit
- **THEN** the read fails with the curated fetch-limit message naming the limit
- **AND** the server's heap does not grow by the size of that value

#### Scenario: Many medium rows in one PostgreSQL batch

- **WHEN** a PostgreSQL source's rows are each well under the fetch limit but one fetch batch of them together is over it
- **THEN** the read fails with the curated batch message, which does not claim that a single row was too large

#### Scenario: A dropped connection is not reported as a limit

- **WHEN** a SQL read fails because the database connection was lost mid-read
- **THEN** the read fails with the generic SQL failure message, not a read-limit message

#### Scenario: The next read of the same source still works

- **WHEN** a read of a saved PostgreSQL source was refused by the fetch limit and a later read of the same source
  returns ordinary rows
- **THEN** the later read succeeds

### Requirement: A SQL read stays within a stated per-read heap budget

A SQL read SHALL keep a running estimate of the heap held by the rows it has kept, and SHALL fail with a curated message
naming the per-read budget as soon as that estimate would pass the budget, without reading further rows. The budget
SHALL cover the whole SQL source load as a pipeline run performs it: the largest batch the driver can hold at once,
the kept rows, and their conversion into the frame the run walks. The largest read the budget admits SHALL be measured
within it. Reads whose estimate stays within the budget SHALL return exactly the rows they return today. The refusal
SHALL reach a pipeline run, a dry run and the source sample as a source limit error naming the source, not as the
generic run failure.

#### Scenario: A wide read at the row ceiling is refused, not run out of memory

- **WHEN** a SQL source with `rowCap` 25000 selects rows whose values together would occupy more heap than the
  per-read budget
- **THEN** the read fails with the curated per-read budget message naming the budget
- **AND** the server does not run out of memory

#### Scenario: The largest admitted read stays within the budget

- **WHEN** a SQL source reads rows whose estimate is just under the per-read budget
- **THEN** the read succeeds and its measured peak heap, through the run's conversion into a frame, is at or below the
  budget

#### Scenario: Realistic tables keep working

- **WHEN** a SQL source reads one of the realistic shapes stated in the change's measurements (for example 25,000
  rows of ten short columns)
- **THEN** the read returns the same rows, values and types it returns today

#### Scenario: A pipeline run reports the source limit

- **WHEN** a pipeline run's SQL root is refused by the per-read budget or the fetch limit
- **THEN** the run fails with the curated message naming the source, not "Pipeline execution failed"

### Requirement: A SQL read keeps its whole-read time limit

Receiving a SQL result in batches SHALL NOT lift the existing 30 s time limit: the limit SHALL bound the whole read,
every batch included, on both dialects. A read past it SHALL fail as a timed-out read fails today, and its connection
SHALL be discarded.

#### Scenario: A slow read is stopped at the time limit

- **WHEN** a SQL source's query produces each batch quickly but takes longer than the time limit in total
- **THEN** the read fails at about the time limit with the SQL failure message and does not complete

### Requirement: SQL read limits are defined in one place

Every SQL read limit (fetch batch size, fetch limit, whole-read time limit, per-read budget and the estimate's coefficients) SHALL be defined
once, alongside the other source read limits, and read from there by every SQL read path; no call site holds its own
value.

#### Scenario: One definition

- **WHEN** the SQL fetch limit or per-read budget is changed in its one definition
- **THEN** every SQL read path (run, dry run, sample, preview, refresh, inference, create) applies the new value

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

### Requirement: The maxRequests refusal reaches every read path curated

A paged read stopped by its `maxRequests` cap while more pages remain SHALL be a read-limit refusal: its curated message
(which names `maxRequests`, its ceiling and how to raise it) SHALL reach a run's error log, a dry run, a step preview,
an Output preview and the sample named for its source, never replaced by "Pipeline execution failed".

#### Scenario: A step preview shows the maxRequests message
- **WHEN** a step preview reads a paged REST root whose pages outnumber its `maxRequests`
- **THEN** the response is `422` and its message names the source and tells the user to raise `maxRequests`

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

### Requirement: The SQL driver's direct reads claim from the rows pool before they connect

Every read the SQL driver makes outside an engine loader unit (schema refresh, source preview, SQL infer,
`analyze-proposal`'s inline SQL roots, the create-time schema fetch of a SQL source on every route that creates one, the
config-edit schema fetch, and the inline-root schema dry run of proposal validate and apply and the patch-set pipeline
resolver) SHALL be its own request-bound loader unit: it SHALL claim its estimate (the driver reserve plus the per-row
SQL claim, never past the per-read budget) from the per-instance source rows pool before it acquires a connection,
while it holds nothing, waiting at most the request claim budget counted from the start of THAT read, and SHALL release
everything when the read returns. A claim still unable to fit at that bound SHALL fail the read with the curated busy
message, and no connection SHALL be attempted for it. Refresh, source preview, SQL infer and `analyze-proposal` SHALL
answer `503` with `Retry-After` and the message. `POST /api/sources` and the config edit SHALL save and carry the
message as `fetchError`. The SQL connection test runs only a probe and keeps no rows, so it SHALL take no claim.

Stated residuals, which narrow the requirements "The rows source reads keep are bounded per instance" and "A read-limit
refusal answers one status on every source-reading route" for these reads until a follow-up changes them:

- A request that makes several direct SQL reads (proposal validate and apply, patch-set preview and apply,
  `POST /api/pipelines` with several inline SQL roots, an assistant turn with several tool calls) gives each read its
  own claim budget, so their waits can add past the server's request timeout; the clause that a load awaited by an
  HTTP request waits less than that timeout does not hold for such a request as a whole.
- A busy refusal of an inline-root read is not a `503` and the inline-root shapes do not all carry the message:
  proposal validate and patch-set preview (and refinement) answer success with no busy signal unless an Output's field
  mapping depends on that root, which is then refused with the existing `400` naming the root's schema read; proposal
  apply answers `201` with a blocked run carrying the message; `POST /api/pipelines`, `POST /api/pipelines/:id/roots`
  and patch-set apply save the source with an empty schema and drop the message.

#### Scenario: A SQL refresh against a full rows pool answers 503 without connecting

- **WHEN** a client refreshes a SQL source's schema while the source rows pool stays full past the claim budget
- **THEN** the response is `503` with `Retry-After` and the curated busy message, before the server's request timeout,
  and no connection was attempted for the read

#### Scenario: Source preview, SQL infer and analyze-proposal answer 503 the same way

- **WHEN** a SQL source preview, a SQL infer or an `analyze-proposal` with an inline SQL root runs while the pool stays
  full
- **THEN** each answers `503` with `Retry-After` and the curated busy message, and no connection was attempted

#### Scenario: Create and config edit keep their shape with the busy message

- **WHEN** a SQL source is created through `POST /api/sources`, or its config is edited so its schema is re-read,
  while the pool stays full
- **THEN** the source is saved, the response carries the curated busy message as `fetchError`, and no connection was
  attempted for the read

#### Scenario: Proposal validate gives no busy signal unless an Output depends on the root

- **WHEN** a proposal with one inline SQL root is validated while the pool stays full
- **THEN** it answers `200` valid when no Output's field mapping depends on that root, and `400` naming the root's
  schema read when one does; no connection was attempted for the read

#### Scenario: Proposal apply records a blocked run

- **WHEN** a proposal with an inline SQL root is applied while the pool stays full
- **THEN** it answers `201` with a blocked run carrying the curated busy message, and no connection was attempted

#### Scenario: Pipeline create drops the message

- **WHEN** `POST /api/pipelines` creates a pipeline with an inline SQL root while the pool stays full
- **THEN** the pipeline and source are saved, the source has an empty schema, the response carries no busy message,
  and no connection was attempted

#### Scenario: The connection test takes no claim

- **WHEN** a SQL connection test runs while the pool is full
- **THEN** it answers as it does today, without waiting on the pool

### Requirement: Header-row shaping is bounded before rows are built

A read with `rowShape` `header_row` SHALL check, before it builds any row, that the header has at most 1,000 columns, that every column name is at most 1,000 characters, that columns × rows to build is at most the JSON value budget (750,000), and that the names' total characters × rows to build is at most 16,777,216, and that at most 8 names share one hash code. Building, classifying and flattening the rows MUST NOT take time that grows with the square of the column count (cells holding scalars). The plain-text length of a numeric header cell MUST be computed without writing the number out. A read over a bound SHALL be a read-limit refusal: `422` with a curated message on the routes that fail on a read error, `fetchError` on create, and the curated message naming the source in a run's error log. "Rows to build" is the smaller of the row limit and the rows the reply has. The message MUST say what to do (lower the row cap, narrow the range, or shorten or rename columns) and MUST NOT hold a cell value or a column name.

A read SHALL build at most as many rows as the source's effective row cap (a run: the rows it was asked for), and SHALL still report the reply's true row count wherever a row count is reported.

#### Scenario: A header number with a huge exponent
- **WHEN** the values are `[[1E+1500000000],[1]]`
- **THEN** the read is refused naming the 1,000-character limit, without the number being written out

#### Scenario: A wide header over many empty rows
- **WHEN** a header of 1,000 columns is followed by 25,000 empty rows and the source's `rowCap` is 25,000
- **THEN** the read is refused naming the cell limit and no row is built

#### Scenario: Long column names repeated over many rows
- **WHEN** a header of 30 names of 1,000 characters is followed by 25,000 empty rows and the source's `rowCap` is 25,000
- **THEN** the read is refused naming the header text limit and no row is built

#### Scenario: Many names with one hash code
- **WHEN** a header holds nine different names that share one hash code
- **THEN** the read is refused as a read-limit refusal and no row is built

#### Scenario: A long sheet at the default row cap
- **WHEN** a sheet of 10 columns and 100,000 rows is run with no `rowCap`
- **THEN** 1,000 rows are read, the result is truncated, and the available row count is 100,000

#### Scenario: A short wide sheet at a high row cap
- **WHEN** a sheet of 900 columns and 500 rows is read with a `rowCap` of 25,000
- **THEN** all 500 rows are read

#### Scenario: Preview of a refused sheet
- **WHEN** a client previews a source whose header has 1,001 columns
- **THEN** the answer is `422` naming the column limit, not `500` or `502`

### Requirement: A BigQuery result schema is checked before its rows are built

A BigQuery read SHALL be refused as a read-limit refusal, before any row is built, when more than 8 column names of the result, or more than 8 sub-field names of one record at any depth, share one hash code. A result SHALL NOT be refused for its column count.

#### Scenario: Colliding column names
- **WHEN** a BigQuery result has nine different column names that share one hash code
- **THEN** the read is refused with the limit message and no row is built

#### Scenario: Colliding names inside a record
- **WHEN** a record nested in another record has nine different sub-field names that share one hash code
- **THEN** the read is refused with the limit message and no row is built

#### Scenario: A wide ordinary table
- **WHEN** a BigQuery result has 10,000 columns with ordinary names
- **THEN** its rows are read in the result's column order

### Requirement: Limit numbers are checked without being expanded

A `rowCap` or `maxResponseBytes` in a request SHALL be range-checked without converting the number to an arbitrary-size integer first, whatever its exponent.

#### Scenario: A row cap with a huge exponent
- **WHEN** a source is created with `rowCap` `1E+1500000000`
- **THEN** the answer is the same `400` as for any other out-of-range `rowCap`

### Requirement: Column names of SQL, CSV and dataset sources are checked before rows are built

A read of a SQL result (one without rows included), a CSV file or a dataset SHALL be refused as a read-limit refusal, before any row is built, when more than 8 different column names share one hash code. A CSV file SHALL be refused the same way when it is uploaded, fetched from a URL, inferred, refreshed or previewed, with the status those routes give the other CSV limits (`413`) and without storing a source or a schema; its header names SHALL be checked both as written and trimmed. The message SHALL be the one header rows use and SHALL NOT hold a name. A read SHALL NOT be refused by this check for its column count. The time of the check itself SHALL NOT grow with the square of the number of names, whichever names are given.

#### Scenario: A SQL result with clashing labels
- **WHEN** a query returns nine different column labels that share one hash code
- **THEN** inference and preview answer the limit message, a run fails naming the source, and no row is built

#### Scenario: A CSV file with clashing headers
- **WHEN** a pipeline runs over a CSV source whose header has nine different names that share one hash code
- **THEN** the run fails with the limit message naming the source

#### Scenario: Adding a CSV file with clashing headers
- **WHEN** such a file is uploaded, fetched from a URL, inferred, refreshed or previewed
- **THEN** the answer is `413` with that message, and nothing is stored or replaced

#### Scenario: Header names that clash only when trimmed
- **WHEN** nine header names share a hash code only after surrounding spaces are removed
- **THEN** the file is refused

#### Scenario: A dataset with clashing columns
- **WHEN** a pipeline runs over a dataset with nine different column names that share one hash code
- **THEN** the run fails with the limit message naming the source

#### Scenario: Eight clashing names
- **WHEN** a SQL result, CSV file or dataset has eight names that share one hash code
- **THEN** its rows are read as before

### Requirement: Collecting and ordering column names takes time in step with the rows

Ordering a page of stored rows by an Output's columns, deriving a draft preview's columns, naming the columns of a join, deriving the columns of a dataset created from a run's rows, summarising a run's rows for an Output's history, and ordering the rows of an insight pack SHALL take time that grows with the names once and each row's own fields once, whichever names are given. The names, their order and the order of keys SHALL be unchanged.

#### Scenario: Joining to, or saving, rows with chosen names
- **WHEN** a run joins to a source, or saves rows as a new dataset, and the rows hold tens of thousands of names whose different hash codes share a bucket
- **THEN** working out the column names takes time comparable to ordinary names, with the same names in the same order

#### Scenario: Summarising rows that each have their own names
- **WHEN** a run ends with thousands of rows that share no names
- **THEN** its history summary looks at each field of each row a fixed number of times, and is the same as before

#### Scenario: A narrow row under a wide schema
- **WHEN** a page of rows with a few fields each is ordered by a schema of tens of thousands of columns
- **THEN** each row costs its own few fields, and the result is byte for byte what it was

### Requirement: A reply may produce at most 750,000 columns
The system SHALL refuse a REST reply whose flattened rows would produce more than 750,000 different column names, counted
where the flattener records a column, before it builds the column list or any row. A name that is only ever the parent of
nested fields is not a column and SHALL NOT count. Names under a path classified as a map, or inside an array, are not
column names and SHALL NOT count. Schema inference, source preview and pipeline runs SHALL give the same fixed message,
which SHALL name the limit and SHALL NOT contain any key or value of the reply. The refusal SHALL be a read-limit refusal:
`422` on the routes that answer read limits, `fetchError` in the create and config-edit envelopes, and the curated message
naming the source in a run's error log.

#### Scenario: A reply with too many fields
- **WHEN** a REST source answers one object with 930,000 different fields
- **THEN** inference, preview and a run each refuse it with the same message, and the message holds none of the names

#### Scenario: The real Sleeper player dictionary
- **WHEN** a REST source with a raised body limit answers the Sleeper player dictionary (656,710 columns) and the rows pool
  has room
- **THEN** its schema is inferred as before

#### Scenario: The boundary
- **WHEN** a reply produces exactly 750,000 different column names
- **THEN** it is not refused by this limit

#### Scenario: Parent-only names do not count
- **WHEN** a reply produces 750,000 columns under parents whose own names are not columns
- **THEN** it is not refused by this limit

### Requirement: REST schema inference charges its columns to the shared rows pool until its response is written
Every REST schema inference reached from a route (a source's infer and refresh, source creation, a source's config edit,
the bare-URL infer, pipeline creation and root addition, pipeline proposal analyze and apply, patch-set preview and apply,
and the assistant conversation's tools) SHALL charge an estimate of the peak heap its
column list and the response built from it take, computed from the counted columns and column-name characters (top-level
names included) before the column list is built, against the per-instance source rows pool.

Each HTTP request SHALL use one schema unit, opened when the request reaches its first REST inference, except that inside
an assistant conversation each tool call SHALL use its own unit. The first unit a request opens SHALL take a small up-front
claim, the only schema acquisition in the request that waits, while the request holds nothing else from the pool; a unit
opened while another unit of the same request is open SHALL take its claim without waiting and SHALL be refused busy at
once when it does not fit. The up-front claim SHALL be taken before that inference's upstream request is issued. Every inference's estimate in the request SHALL then be
charged without waiting. A request that runs no REST inference SHALL take no schema claim, and its SQL reads SHALL claim as
they do today. Any other rows-pool acquisition in the same request (a SQL root, or the pipeline run an apply starts inside
the request) SHALL NOT wait once the request holds pool capacity; it SHALL be refused busy at once when it does not fit, and
an apply whose run is refused SHALL be rolled back as a busy run is today.

An estimate that does not fit the free pool SHALL fail the inference at once with the pool's busy refusal. An estimate
larger than the pool's whole capacity SHALL fail with a fixed read-limit refusal that names the limit and quotes no key or
value. On the routes that answer read limits the busy refusal SHALL answer `503` with `Retry-After` and the too-wide
refusal `422`; on create and config edit both SHALL be reported in `fetchError` of the existing envelope; every other
route SHALL report them in the error shape it already uses for a root's read-limit refusal.

Where the response carries the inferred column list, the charge SHALL be held until that response has been written to the
client or its connection has ended; a response carrying a charge SHALL be sent within 60 s of being produced, and a client
that has not taken it all by then SHALL have its connection dropped and the charge released. A dry-run or check phase whose
schemas are not carried into the response SHALL release its charges when that phase completes, so one root is never
held more than once in a request. Where the response does not
carry the column list, the charge SHALL be held until the request's handler completes; inside an assistant conversation,
until the tool call that inferred completes. A charge SHALL in any case be released no later than 80 s after its unit was
opened, whatever the route's own request timeout, so a response the server never renders cannot keep it. Each user SHALL hold
at most 4 such charges at once; a request that would open a 5th SHALL be refused busy at once. It SHALL be released exactly once on every outcome:
success, refusal, upstream failure, a rejected or failed route, a client that disconnects, a request that times out, or an
abandoned request. Inferences whose estimate fits SHALL infer exactly the schema they infer today.

A response that carries a column list SHALL be written from the column list a piece at a time, without building the whole
response in memory, and its body SHALL be byte-identical to the body today's code writes for the same data, with the same
status, content type and framing (`Content-Length` where it is set today, chunked where it is chunked today), except that
the create envelope (a source create, or a config edit) carries the column list once: when it has `inferredSchema`, its
`source.inferredSchema` is `[]` (HEL-2240, `fetch-error-envelope`) and every other byte is unchanged. Saving an
inferred schema SHALL answer from the column list it wrote, not by reading the stored column back; the pipeline run inside
an apply request SHALL read its root without the stored column list; and the stored schema-drift baseline SHALL be the same
bytes today's code stores.

#### Scenario: Several very wide replies at once
- **WHEN** three or four inferences of a flat 930,000-field reply, four of a nested 197,000-field reply, or sixteen of a
  nested 100,000-field reply run at once on one instance with the production heap
- **THEN** each either completes or is refused (busy, too many columns or too wide), and the server does not run out of memory

#### Scenario: The pool is full
- **WHEN** an inference's estimate does not fit the free capacity of the rows pool
- **THEN** it is refused with the busy refusal without building its column list, and the refusal names no field

#### Scenario: Busy on create
- **WHEN** a source is created and its inference is refused busy or too wide
- **THEN** the source is created without a schema and the refusal text is in `fetchError`

#### Scenario: Busy on config edit
- **WHEN** a source's config is edited and its re-inference is refused busy or too wide
- **THEN** the edit is saved without a new schema and the refusal text is in `fetchError`

#### Scenario: A SQL refresh while the pool is momentarily full
- **WHEN** a SQL source is refreshed while the rows pool is momentarily full
- **THEN** it takes no schema claim and its read waits and is granted or refused exactly as before this change

#### Scenario: A response that is never sent
- **WHEN** the client disconnects before the response is produced, or the route outlives the request timeout
- **THEN** the charge is released no later than the fixed bound, and the pool is back to the capacity it had before

#### Scenario: A client too slow for the send deadline
- **WHEN** a client takes longer than 60 s to read a response that carries a charge
- **THEN** its connection is dropped at the deadline, a create or config edit has already been saved, and the pool is back
  to the capacity it had before

#### Scenario: A fifth open charge for one user
- **WHEN** a user already holds 4 open charges and starts another REST inference
- **THEN** it is refused busy at once, and another user's inference is not affected by that limit

#### Scenario: A client that does not read
- **WHEN** a client requests an inference and does not read the response
- **THEN** the charge stays held until the 60 s send deadline drops the connection, and the pool is then back to the
  capacity it had before

#### Scenario: The charge is released
- **WHEN** an inference succeeds, is refused, fails upstream or is abandoned
- **THEN** once its response is written or its connection or work ends, the rows pool is back to the capacity it had before

#### Scenario: A pipeline created with a REST root and a SQL root
- **WHEN** a pipeline is created, or a proposal applied, with a REST root followed by a SQL root
- **THEN** the REST root's charge is held on the request's unit, the SQL root's claim does not wait, and the pool is back to
  the capacity it had before once the request ends

#### Scenario: A proposal apply with a large inline REST root
- **WHEN** a proposal is applied with one inline REST root whose estimate is more than half the pool, on an otherwise
  empty pool, and the apply dry-runs the root before creating it
- **THEN** the dry run's charge is released when the dry run ends, the create's charge fits, and the apply succeeds

#### Scenario: A chunked apply response
- **WHEN** a proposal apply answers with a chunked response
- **THEN** the response stays chunked, the charge is held until the last chunk is taken or the send deadline passes, and
  is then released

#### Scenario: A long assistant turn
- **WHEN** an assistant conversation turn infers a REST source's schema in a tool call and keeps running past 80 s
- **THEN** the charge is released when the tool call completes, and never later than 80 s after it was taken

#### Scenario: A dry run with several roots
- **WHEN** a pipeline proposal analyze request resolves a REST root and then a SQL root while the REST root's charge is held
- **THEN** the SQL root's claim does not wait: it is granted at once or refused busy

#### Scenario: An ordinary wide reply
- **WHEN** a REST source answers a few thousand distinct fields and the pool has room
- **THEN** its schema and its response are the same as before this change, apart from the create envelope's empty
  `source.inferredSchema`

#### Scenario: A streamed response is byte-identical
- **WHEN** a REST source with an ordinary or a Sleeper-sized reply is inferred, refreshed or applied in a proposal
- **THEN** the response body has the same bytes as the body today's code writes, and the same status, content type and
  framing

#### Scenario: A streamed create envelope carries the list once
- **WHEN** a REST source with an ordinary or a Sleeper-sized reply is created or edited and its schema is inferred
- **THEN** the response body equals the plain JSON of the envelope with `source.inferredSchema` empty, with the same status,
  content type and framing as before, and a `Content-Length` equal to its bytes

#### Scenario: A save answers from what it wrote
- **WHEN** a source is created, edited or refreshed with an inferred schema
- **THEN** the stored schema is the same as before this change, the response is the same apart from the create envelope's
  empty `source.inferredSchema`, and the stored column is not parsed again to build the response

#### Scenario: The schema-drift baseline after a run
- **WHEN** a pipeline run succeeds, for a root whose stored schema is canonical, uses legacy or unknown types, has extra
  keys or a non-boolean nullable, is empty, cannot be parsed, or whose source is missing or not owned
- **THEN** the stored baseline holds the same bytes as before this change, or is left unchanged where it was left unchanged
  before, and the drift comparison gives the same result

#### Scenario: A Sleeper-sized apply
- **WHEN** a proposal is applied with one inline REST root the size of the Sleeper player dictionary (656,710 columns of 16
  characters as one flat object), on an otherwise empty pool of the real size
- **THEN** the unit admits the dry run, the create and the save (its peak is at or under the 352 MB pool, no charge is
  refused), the dry-run phase is released before the write, and the pool is back to full once the response is written; the
  run that follows is refused `422` by the pre-existing 2,000,000-character row limit (a dictionary is one row about 18 MB
  wide as JSON), which this change does not alter, so nothing is created, exactly as before this change. What is proven is
  that the schema unit does not refuse such a root and releases its dry-run phase, not that a Sleeper dictionary can be
  applied as one root. The release of the check phase of a patch set and of an assistant patch, and the run's zero-wait
  claim, are proven separately on small injected pools (the phase-release and run-claim scenarios above)

#### Scenario: An apply whose run does not fit
- **WHEN** the pipeline run inside an apply request needs more rows-pool capacity than is free
- **THEN** it is refused busy at once without waiting, the apply is rolled back, and the pool is back to the capacity it
  had before

#### Scenario: Concurrent assistant tool calls
- **WHEN** an assistant conversation runs two REST tool calls in the same step at once, the first holding pool capacity, and
  the second's claim does not fit
- **THEN** the second is refused busy at once without waiting, and the pool is back to the capacity it had before once both
  calls complete

#### Scenario: A run whose stored schema cannot be read
- **WHEN** a pipeline runs a root whose stored column list is not an array of objects with a string name and type
- **THEN** the run fails as it does before this change

#### Scenario: A user string shaped like the stream's marker
- **WHEN** a response that carries a column list also carries a user string equal to a splice marker
- **THEN** the body is the same as the plain JSON of that response, or the response fails; an array is never placed in the wrong spot

### Requirement: Pipeline creation and apply read a root's stored column list only under a claim, without a full parse
Creating a pipeline (`POST /api/pipelines`, and every proposal, combined-proposal, patch-set, assistant or first-run
apply that creates one), validating or applying a pipeline proposal, and previewing or applying a patch-set pipeline
edit, SHALL check that a root named by an existing source id exists and belongs to the caller without reading that
source's stored column list. Analyzing a proposal (`analyze-proposal`, before any apply) is covered by the requirement on
reading a stored source. A step that needs no column list (a dry run or creation with no Outputs, whether or not it has steps)
SHALL read none and take no claim for one.

A step that needs a root's column list (a dry run, or a creation, with Outputs) SHALL use the column list the
same request wrote for that root when the request created the root itself, and SHALL NOT read it back from storage. For
every other root it SHALL read the stored column list at most once per step, building only the column entries (name,
type, nullability) without holding the stored document or a parsed copy of it in memory, and, unless the
step's lists are together of ordinary size (at most 20,000 columns and 640,000 name characters), only after claiming, from
the per-instance source rows pool, one estimate covering every stored list that step reads, those of joined, unioned and
looked-up sources included, computed from stored column
counts and column-name characters without reading any column list into memory. The column entries SHALL equal those
today's read produces, including the canonical type and its warning for an unrecognised stored type.

A step of ordinary size SHALL take no claim and SHALL NOT be refused because the pool is full. That claim SHALL be a single acquisition per step, taken after the step's other waiting acquisitions, so the request
never holds it while waiting for another. It SHALL NOT wait once the request holds pool capacity, and otherwise SHALL wait
as a SQL read's claim does today. It SHALL be released exactly once on every outcome: a dry run's when the dry run ends
and before anything is written, a creation's when the creation completes. An estimate larger than the pool's whole
capacity SHALL refuse with the fixed too-wide refusal, and a claim that does not fit with the pool's busy refusal,
before any list is read, each reported the way that route already reports a root's read-limit refusal and naming no
field; no pipeline, step, Output or inline source SHALL be left behind.

Every creation, validation, preview or apply whose claims fit SHALL produce exactly the pipeline, steps, Outputs, sources
and response it produces today. Adding a root to an existing pipeline SHALL behave as today. A read that finds more
columns or column-name characters than its claim was sized for SHALL stop and refuse busy.

#### Scenario: A simple create over a wide root
- **WHEN** a pipeline with no steps or Outputs is created over an existing source with a very wide stored column list
- **THEN** no column list is read, no rows-pool claim is taken for it, and the pipeline is created as before

#### Scenario: A create with steps but no Outputs over a wide root
- **WHEN** a pipeline with steps and no Outputs is created over an existing source with a very wide stored column list
- **THEN** no column list is read, no rows-pool claim is taken for it, and the pipeline and its steps are created as
  before

#### Scenario: A create with Outputs over a wide existing root
- **WHEN** a pipeline with Outputs is created over an existing source with a very wide stored column list
- **THEN** that column list is read once, after its estimate was claimed from the rows pool, and the pool is back to the
  capacity it had before once the creation ends

#### Scenario: A Sleeper-sized existing root on an empty pool
- **WHEN** a proposal with Outputs is applied over an existing source whose stored column list has about 657,000 columns,
  on an otherwise empty pool
- **THEN** the apply succeeds and its response is the same as before

#### Scenario: The pool is full at create
- **WHEN** a create that needs an existing root's column list runs while its estimate does not fit the free pool and the
  request already holds pool capacity
- **THEN** it is refused busy at once, the column list is never read, and nothing is left behind

#### Scenario: A proposal apply over an existing wide root
- **WHEN** a proposal with Outputs is applied over an existing source with a very wide stored column list
- **THEN** the resolve step reads no column list, the dry run and the creation each read it once under a claim, the dry
  run's claim is released before anything is written, and the apply's response is the same as before

#### Scenario: A patch-set pipeline creation over an existing wide root
- **WHEN** a patch-set that creates a pipeline with Outputs over an existing wide root is previewed or applied
- **THEN** its ownership check reads no column list, and each column-list read is taken under a claim as above

#### Scenario: An apply that created its own wide root
- **WHEN** a proposal apply creates a wide REST root and then creates the pipeline with Outputs over it
- **THEN** the pipeline creation uses the column list the apply wrote, reads nothing back, takes no second claim for that
  root, and the apply's response is the same as before

#### Scenario: An inline SQL root and a wide existing root on a busy pool
- **WHEN** a create with Outputs names an inline SQL root and a wide existing root while the pool has no room
- **THEN** the request never holds the existing root's claim while waiting for the SQL root's, it gets one refusal, and
  nothing is left behind

#### Scenario: Two existing wide roots that do not fit together
- **WHEN** a create with Outputs names two existing wide roots whose summed estimate exceeds the pool's whole capacity
- **THEN** it is refused with the too-wide refusal before either column list is read

#### Scenario: A stored unrecognised type
- **WHEN** an existing root's stored column list carries a type that is not canonical
- **THEN** the column is read as `string` and the same warning is logged as today

#### Scenario: A root the caller does not own
- **WHEN** a create, proposal validation or apply, or a patch-set names a source id the caller does not own or that
  does not exist
- **THEN** it is refused not found exactly as before, and no column list is read

#### Scenario: An ordinary root on a full pool
- **WHEN** a pipeline with Outputs is created over an existing source with an ordinary column list while the pool has no
  free capacity
- **THEN** no claim is taken for the list and the pipeline is created

### Requirement: A REST read holds shared capacity until it has ended, and no longer than its deadline
A REST read's large-read permit, principal slot and body reservation SHALL be released when the read has ended, and SHALL
NOT be released while one of its requests may still be receiving bytes, including when the caller was already answered.
A server that never finishes its answer SHALL NOT keep any of them past the read's deadline by more than the time the
aborted request takes to end.

#### Scenario: A silent server gives the permit back at the deadline
- **WHEN** an opt-in REST read's server never answers
- **THEN** once the read's deadline has passed and its connection is closed, the next opt-in read gets the permit

#### Scenario: A silent server gives the slot and body reservation back at the deadline
- **WHEN** a default-limit REST read's server never answers
- **THEN** once the read's deadline has passed and its connection is closed, the principal's slot is free and the body
  pool is at its full capacity

#### Scenario: An aborted request that does not end
- **WHEN** a read's request was aborted at its deadline but has not ended a few seconds later
- **THEN** the caller is answered with the curated error, and the capacity stays held until the request ends

#### Scenario: A paged opt-in read is answered while a page is still arriving
- **WHEN** an opt-in paged read passes its total time budget while a page's body is still being received
- **THEN** the caller gets the time-budget error at once, and the large-read permit is released only after that request
  has ended

### Requirement: Reading a source never loads its stored column list unless the list is used, and then within the shared budget
Every read of a stored source SHALL leave the source's stored column list out unless the caller uses the columns. This
covers ownership, existence, name, kind and configuration checks, row reads and writes, renames, deletes, tagged teardown,
startup migrations, scheduled and dataset-triggered runs including their joined, unioned and looked-up sources, source
sampling, and the data-source entries of the workspace context, workspace search and assistant tools. Such a read SHALL
succeed whatever the list's width.

A caller that uses the columns SHALL receive the same entries as before (name, canonical type, nullability, with the same
warning for an unrecognised stored type), read without holding the stored document or a parsed copy of it in memory. When
the lists of one step are together larger than the ordinary size (20,000 columns and 640,000 name characters), the step
SHALL first claim one estimate covering all of them from the per-instance source rows pool, computed from stored counts,
as its last waiting acquisition, and SHALL release it exactly once on every outcome: when the response's bytes are
written for an analysis whose lists go into its response, when the step ends otherwise. Such an analysis (full and batched
analyze, node capabilities, analyzing a proposal) SHALL write its response from the claimed lists without holding a JSON
copy, a text copy or a byte copy of any list, and SHALL charge the lists its steps derive before it answers; the body SHALL be
byte-identical to before, the columns added, removed or retyped since the last run included. The stored drift baseline SHALL be
compared without being read into memory. A charge that could not fit even if the request were alone, because of what the
request itself already holds, SHALL be refused as too wide, never as busy. A list that is only checked SHALL give its claim back when that check ends, so several checks in
one request do not add up. A step of ordinary size SHALL take no claim, so it is never
refused because the pool is full. An estimate larger than the pool's whole capacity SHALL be
refused with the fixed too-wide refusal (422) and a claim that does not fit with the pool's busy refusal (503), before any
list is read. This covers analyzing a pipeline (full and concise), node capabilities, expression validation, analyzing a
proposal, the column check of an Output at a saved node, the secondary-source schemas of a create or dry run, the previous
list a file refresh or a config edit answers with, and a patch-set
data-source edit's prior state. The batched analyze (`context-analyze`) SHALL NOT fail for width or a full pool: it SHALL
omit the pipelines whose lists do not fit, which a client then analyzes one by one.

A refresh or a config edit SHALL answer with the same column list as before. When it needs a claim for that list before
anything is saved, a refusal SHALL save nothing. When a config edit was saved, its re-read failed, and the previous list is
too large to be claimed at that moment, the answer SHALL be 503 with a message that says the edit was saved.

A patch-set data-source edit's charge SHALL also cover the JSON copy of the list its result carries and SHALL be held until
the patch-set request's response is marshalled, for a preview, an apply and an undo alike. When no other edit of the set reads
that source's columns, the parsed list SHALL be dropped once the copy is built and only the copy's own cost SHALL stay charged.

A patch-set apply or undo refused for a column list SHALL change nothing: every list a later write of the request needs
SHALL be claimed before its first write, an undo's for all of its data-source restores before anything is restored. A patch set
SHALL be judged whole before its first write, the claims its inline SQL and REST roots take included: what the request keeps to
its end plus the most it holds for one step only SHALL fit the pool, or the set SHALL be refused as too wide (422). That verdict
SHALL NOT depend on the order of the edits, and a preview SHALL refuse what the apply would refuse.

#### Scenario: A wide rename beside a pipeline create over an inline SQL root
- **WHEN** a patch set renames a source with about 657,000 stored columns and creates a pipeline over an inline SQL root, with no
  other edit reading the renamed source, in either order, on an otherwise empty pool
- **THEN** its preview and its apply succeed

#### Scenario: A set with an inline root that cannot fit
- **WHEN** a patch set's kept lists leave no room for the claim an inline SQL or REST root takes
- **THEN** preview and apply answer 422 too wide in every order of the edits, and nothing is written

#### Scenario: An undo of several edits on a full pool
- **WHEN** a patch set that renamed a wide source and created an Output is undone while the pool has no room
- **THEN** it answers the busy 503, the Output and the new name are both still there, and the same undo later restores both

#### Scenario: An apply that could not hold a later create's list
- **WHEN** a patch set deletes a pipeline, creates a pipeline with Outputs over a wide source, and renames another wide
  source whose lists together do not fit the pool
- **THEN** it is refused too wide, and the pipeline it would have deleted is still there

#### Scenario: A full pool does not refuse an ordinary analyze
- **WHEN** a pipeline over sources with ordinary column lists is analyzed while the rows pool has no free capacity
- **THEN** it answers 200 with the same body as before and takes no claim

#### Scenario: A wide analyze claims before it reads
- **WHEN** a pipeline over a source with a very wide stored list is analyzed while its estimate does not fit the pool
- **THEN** it is refused busy with 503 before any list is read, and the pool's free capacity is unchanged afterwards

#### Scenario: A Sleeper-sized analyze on an empty pool
- **WHEN** a pipeline over a source with about 657,000 stored columns is analyzed on an otherwise empty pool
- **THEN** it answers 200 with the same body as before and no whole stored document is parsed

#### Scenario: Several wide analyzes at once
- **WHEN** three analyzes of a pipeline with five steps over a source with about 657,000 stored columns run at the same
  time
- **THEN** the backend does not run out of memory, at least one answers 200, and each other answers 200 or the busy 503

#### Scenario: A patch set adds several Outputs to a wide pipeline
- **WHEN** a patch set creates three Outputs at steps of one pipeline over a source with about 657,000 stored columns, on
  an otherwise empty pool
- **THEN** its preview and its apply succeed as before

#### Scenario: A Sleeper-sized source that changed since the last run
- **WHEN** a pipeline with two column-deriving steps is analyzed on an otherwise empty pool over a source with about 657,000
  stored columns that differs from the baseline of its last run
- **THEN** it answers 200 with the same drift and body as before

#### Scenario: A patch set edits a wide source and adds an Output over it
- **WHEN** a patch set renames a source with about 657,000 stored columns and creates an Output at a step over it, in either
  order, on an otherwise empty pool
- **THEN** its preview and its apply succeed as before

#### Scenario: A patch set edits two wide sources
- **WHEN** a patch set renames two sources whose charges together exceed the pool's whole capacity
- **THEN** it is refused with the too-wide refusal, not the busy one, and nothing is changed

#### Scenario: A file source is refreshed
- **WHEN** a CSV, text, PDF or image source is refreshed
- **THEN** the response carries the same column list as it did before this change, never an empty one

#### Scenario: A wide source is only checked
- **WHEN** a request only needs a wide source to exist, belong to the caller, or be of a kind (a row write, a delete, a
  pipeline edit, a first-run build, a scheduled run's join)
- **THEN** its stored column list is not read and no claim is taken for it

#### Scenario: A patch-set rename of a wide source
- **WHEN** a patch set renames a source with a very wide stored list
- **THEN** preview and apply return the same states and the same fingerprint as before, the list is read once under a
  charge, and the apply does not read it again

### Requirement: The sources list streams wide column lists in bounded batches
`GET /api/data-sources` and the response of a rename SHALL carry each source's column list exactly as before, byte for
byte. When the page's lists are together of ordinary size, it SHALL be answered as an ordinary response with a content
length, take no claim, and use a number of database statements that does not depend on the number of sources; each
source SHALL be paired with the list of the same version of its row. Otherwise the lists beyond the ordinary size SHALL be
streamed in batches of a fixed maximum of columns and name characters, one batch in memory at a time, so the memory of a
page does not grow with the number or the width of its sources. What such a page holds at once SHALL be charged once,
before the response starts, and held until the response ends; no page SHALL be refused as too wide. A source that is
changed, widened or deleted before its last batch was read SHALL end the response as failed, never deliver a mixed or an
empty list. A list of more than 20,000 columns SHALL NOT be scanned before the response starts; an entry of it that does not
map (only a write outside the application can make one) SHALL end the response as failed. A rename whose answer needs a claim
SHALL take it before the name is saved, so that a refusal SHALL save nothing.

#### Scenario: Several Sleeper-sized sources
- **WHEN** the caller lists a page holding three sources of about 657,000 columns each
- **THEN** the response is complete and byte-identical to before, and at no time does the request hold more than the
  ordinary lists and one batch of columns

#### Scenario: An ordinary page on a full pool
- **WHEN** the caller lists 200 sources of 100 columns each while the rows pool has no free capacity
- **THEN** the response is 200, byte-identical to before, has a content length, and uses the same number of statements as
  a page of two sources

#### Scenario: A wide page on a full pool
- **WHEN** a page needs a charge and the pool has no room within the request's wait
- **THEN** it answers 503 with the busy refusal before any body byte is sent

#### Scenario: A source refreshed or deleted mid-stream
- **WHEN** a wide source is rewritten or deleted after the first of its batches was sent
- **THEN** the response fails instead of completing

#### Scenario: The caller goes away
- **WHEN** the client disconnects while a wide page is being streamed
- **THEN** no further batch is read and the charge returns to the pool

### Requirement: A PostgreSQL source's answer is checked before it is read

On every connection to a PostgreSQL source, before and after login, with and without TLS, Helio SHALL check the sizes
stated in the server's answer before the driver acts on them. A message SHALL end where its stated size says. The cells
of a row SHALL add up to the row's message. A message that is not a row SHALL be at most 1 MiB. The cells of one batch
SHALL be at most the stated fetch limit, counted as before. The rows, columns, errors and settings of an answer SHALL
have a total limit too, also when they are empty. Notices, which Helio does not use, SHALL be left out and not kept,
whatever their number. An answer that breaks one of these SHALL end the read with an error Helio already has, and its
connection SHALL be closed and never used again. No row or cell that the fetch limit and the per-read budget accept SHALL
be refused, except as busy when the rows pool has no room. What a read holds above its reserve SHALL be counted in the
rows pool at its real size. A pooled connection that keeps more than a small stated amount after a read SHALL be closed
instead of kept, without refusing anything. The checks of the server's certificate and host name, and the rules on
which hosts a source may reach, SHALL stay as they are.

#### Scenario: A row's cells do not add up

- **WHEN** a cell of a PostgreSQL answer states a size that does not fit in its row's message
- **THEN** the read ends with the generic SQL failure message and the connection is not used again

#### Scenario: A message before login is over the limit

- **WHEN** a message that arrives before login, over a plain or a TLS connection, states more than 1 MiB
- **THEN** the connection attempt ends with the generic SQL failure message

#### Scenario: A batch is over the fetch limit

- **WHEN** one batch of a PostgreSQL answer holds more than the fetch limit
- **THEN** the read ends with the same curated fetch-limit message as before, naming the limit

#### Scenario: Many empty rows

- **WHEN** one batch holds rows of no cells until their total is over the limit
- **THEN** the read ends with the curated fetch-limit message

#### Scenario: A wide row and a large cell

- **WHEN** a PostgreSQL source returns rows of 1,664 columns, or one cell just under the fetch limit
- **THEN** the read returns them, with the same values as before

#### Scenario: A large batch is counted while the next one arrives

- **WHEN** a read holds more than its reserve, because one large batch is still held while the next arrives
- **THEN** the excess is charged to the rows pool at its real size and returned when the driver drops it
- **AND** when the pool has no room, the read ends with the existing busy message

#### Scenario: Ordinary reads at the same time

- **WHEN** several ordinary reads, whose batches fit in the reserve, run at once
- **THEN** they charge nothing beyond what they charged before

#### Scenario: Many notices

- **WHEN** a query of an ordinary PostgreSQL source raises a large number of notices, or a very long one
- **THEN** the read returns its rows, and the connection keeps none of the notices

#### Scenario: A pooled connection is read again

- **WHEN** a saved PostgreSQL source is read twice and the first read was not refused
- **THEN** the second read uses the same connection and returns the same rows

### Requirement: Testing a PostgreSQL connection has a small limit of its own

Testing a connection to a PostgreSQL source SHALL run under a fixed fetch limit of 1 MiB, not the limit of a read. A
connection test that passes that limit SHALL answer with the existing message for a failed connection.

#### Scenario: The answer to a connection test is over the limit

- **WHEN** the answer to a connection test holds a row larger than 1 MiB
- **THEN** the test answers "SQL connection failed"

#### Scenario: An ordinary connection test

- **WHEN** a user tests a connection to an ordinary PostgreSQL server
- **THEN** the test succeeds as before
