## ADDED Requirements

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
status, content type and framing (`Content-Length` where it is set today, chunked where it is chunked today). Saving an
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
- **THEN** its schema and its response are the same as before this change

#### Scenario: A streamed response is byte-identical
- **WHEN** a REST source with an ordinary or a Sleeper-sized reply is inferred, refreshed, created or edited, or applied
  in a proposal
- **THEN** the response body has the same bytes as the body today's code writes, and the same status, content type and
  framing

#### Scenario: A save answers from what it wrote
- **WHEN** a source is created, edited or refreshed with an inferred schema
- **THEN** the stored schema and the response are the same as before this change, and the stored column is not parsed
  again to build the response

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
- **THEN** the body is byte-identical to before this change, or the response fails; an array is never placed in the wrong spot
