## ADDED Requirements

### Requirement: The data one read holds is limited in total
A BigQuery read SHALL estimate the memory of the schema and of every row BEFORE the row is kept, and SHALL stop with a
read-limit error as soon as the total passes 192 MB, however many pages it took and in both query and table mode. This
SHALL hold for a pipeline run, a sample, a preview and schema inference. The error SHALL name the limit, SHALL advise
reading fewer rows or selecting fewer or narrower columns, SHALL NOT repeat any text from the response, and SHALL be
classified as a read limit (`422` on preview, refresh and infer; `fetchError` on create; a curated run failure).

#### Scenario: Many pages, each under the page limit, pass the total
- **WHEN** a query-mode read receives pages of large cells that are each under the 8 MiB page limit and whose rows
  together pass the total limit
- **THEN** the read fails with the total-size message and requests no further page

#### Scenario: Table mode is limited the same way
- **WHEN** a table-mode read receives the same pages from the table-data API
- **THEN** it fails with the same message and requests no further page

#### Scenario: An ordinary multi-page read still works
- **WHEN** a read needs several pages and its rows stay under the limit
- **THEN** it returns every row up to the row cap, in order

### Requirement: Rows are never decoded without a schema
A query-mode read whose reply holds rows before any reply has carried a schema SHALL fail with a fixed message and SHALL
NOT return rows without their columns.

#### Scenario: Rows arrive before the schema
- **WHEN** the first query reply holds rows and no schema
- **THEN** the read fails with a message saying BigQuery returned rows without a schema

### Requirement: Held rows count against the shared pool while pages arrive
The rows of a page SHALL be counted against the shared source-rows pool before the next page is requested. When the pool
is full the read SHALL stop at once with the existing busy refusal (`503` with a retry-after). Schema inference SHALL
take a claim on the same pool. Everything counted SHALL be released when the read ends by success, error or deadline (a
pipeline run's rows stay counted until the run hands them over, as for `sql` and `rest_api` roots), and at the deadline
the read SHALL also drop the rows it holds, even when a request is still in flight.

#### Scenario: The pool sees page one before page two is requested
- **WHEN** a read's first page is larger than its opening claim
- **THEN** when the request for the second page arrives, the pool's use is above what it was before the read by the
  estimate of the schema and that page's rows, which is more than the opening claim

#### Scenario: The budget returns after every ending
- **WHEN** a standalone read ends by success, by the total limit, by a busy pool, by an API error on a later page, or by
  the deadline
- **THEN** the shared pool's use returns to what it was before the read

### Requirement: One reply is bounded before it is parsed
Every reply of a BigQuery read or connection test SHALL use the reservations of a default-limit REST read: at most four
requests in flight per source owner (shared with that owner's REST reads), a body reservation taken before the request
is sent, a density check before parsing, and a parse reservation kept until the page's rows are counted. A refusal by
one of these limits, or by the 8 MiB page limit, SHALL be a read-limit error whose advice applies to a BigQuery source. A
wait for a slot or a pool SHALL last at most 10 seconds and end in the busy refusal (`503` with a retry-after). A read
that reaches its 30 second deadline in any phase SHALL end with the timeout message.

#### Scenario: The owner's slots stay taken
- **WHEN** four requests of the same owner hold every slot for longer than the 10 second wait
- **THEN** a fifth read fails with the busy refusal, and no request of it reaches BigQuery

#### Scenario: A stalled reply ends at the deadline
- **WHEN** BigQuery sends the start of a page and then nothing until the deadline
- **THEN** the read fails with the timeout message, not a generic request failure

#### Scenario: A page over the page limit is a read limit
- **WHEN** BigQuery answers with a page larger than 8 MiB
- **THEN** the read fails with a read-limit message that names the page limit and does not mention `maxResponseBytes`

#### Scenario: Reservations return after the read
- **WHEN** a read ends by success, error or deadline
- **THEN** the owner's request slots and the body and parse pools return to their starting values once no request is in
  flight

#### Scenario: Pages with no rows do not grow memory
- **WHEN** BigQuery keeps answering with an empty page and another page token
- **THEN** the read ends with the timeout message at its deadline, having held no rows
