# bigquery-connector Specification

## Purpose
Lets a user read a Google BigQuery query result or table into helio as a live source, authenticated with a
service-account key that helio stores encrypted and never returns, with reads that are read-only and billing-capped.

## Requirements

### Requirement: Create a BigQuery source
`POST /api/sources` with `type: "bigquery"` SHALL accept a config with `projectId` (required), exactly one of
`query` (query mode) or `dataset` + `table` (table mode), optional `location`, optional `rowCap` (1..25000), and a
write-only `serviceAccountKey` (the service-account JSON key file content, required on create). The key SHALL be
validated before anything is stored: it SHALL parse as JSON with `type` equal to `service_account`, a non-empty
`client_email`, a `private_key` that parses as a PKCS#8 RSA key, a `token_uri` that is absent or exactly
`https://oauth2.googleapis.com/token`, and a `universe_domain` that is absent or `googleapis.com`. On success the source and its encrypted key SHALL be stored together,
and the response SHALL be `201` with the source and the create fetch-error envelope (`fetchError` set when the first
read failed, absent when it succeeded). `DataSourceKind.parseKind("bigquery")` SHALL round-trip.

#### Scenario: Valid query-mode create reads rows and a typed schema
- **WHEN** a user creates a `bigquery` source with a valid key and `query: "SELECT name, n FROM ds.t"`, and BigQuery
  answers with a schema `name STRING NULLABLE, n INT64 REQUIRED` and two rows
- **THEN** the response is `201` with no `fetchError`, the source's schema has `name` as `string` nullable and `n` as
  `integer` not nullable, and a preview returns the two rows

#### Scenario: Both or neither read modes are rejected
- **WHEN** a create sends both `query` and `table`, or neither
- **THEN** the response is `400` naming the rule, and nothing is stored

#### Scenario: A malformed key is rejected without echoing it
- **WHEN** a create sends a `serviceAccountKey` that is not a service-account JSON key
- **THEN** the response is `400` whose body does not contain any part of the submitted key, and nothing is stored

#### Scenario: A key naming a foreign token endpoint is rejected with no outbound request
- **WHEN** a create sends an otherwise valid key whose `token_uri` is `http://169.254.169.254/token`
- **THEN** the response is `400`, nothing is stored, and no request reaches that host or any token endpoint

#### Scenario: A sample over a BigQuery source returns its rows
- **WHEN** `GET /api/data-sources/:id/sample?load=true` is called for a `bigquery` source and BigQuery answers with rows
- **THEN** the sample returns those rows, not an "Unsupported source type" error

### Requirement: The service-account key is never returned
No API response, MCP tool result, error message or log line SHALL contain the service-account key or its
`private_key`. The source's config in every response SHALL carry `clientEmail` and `hasServiceAccountKey: true`
instead of the key. Deleting the source SHALL delete its stored key in the same transaction.

#### Scenario: Responses carry no key material
- **WHEN** a `bigquery` source is created, listed, fetched by id, previewed and refreshed
- **THEN** none of those response bodies contain the key's `private_key` value or the string `PRIVATE KEY`

#### Scenario: Deleting the source deletes its key
- **WHEN** a user deletes a `bigquery` source
- **THEN** its encrypted key row no longer exists afterwards

### Requirement: Reads are read-only
A query SHALL be refused before any request to BigQuery when the read-only SQL guard rejects it (DDL, DML, scripting,
multiple statements). Every query SHALL then be dry-run, and SHALL be refused unless the dry run reports the statement
type `SELECT`. The access token SHALL be requested with only the read-only scope
`https://www.googleapis.com/auth/cloud-platform.read-only`, from Google's fixed token endpoint
`https://oauth2.googleapis.com/token`, whatever token URL the key names.

#### Scenario: DML is refused before execution
- **WHEN** a create or read uses `query: "DELETE FROM ds.t WHERE true"`
- **THEN** it fails with a read-only message and no request reaches the BigQuery API

#### Scenario: A non-SELECT dry run is refused
- **WHEN** the guard passes a query but the dry run reports a statement type other than `SELECT`, or none
- **THEN** the read fails with a read-only message and the query is not run

#### Scenario: Only the read-only scope is requested
- **WHEN** the connector builds its credentials for a token request
- **THEN** the requested scope set is exactly `https://www.googleapis.com/auth/cloud-platform.read-only` and the
  token endpoint is `https://oauth2.googleapis.com/token`

#### Scenario: A query that masks code from the SQL guard is still refused
- **WHEN** a query passes the read-only SQL guard but the dry run reports a statement type other than `SELECT`
- **THEN** the read is refused and no real query is sent

### Requirement: Query billing is capped at 1 GiB
Every query-mode read SHALL be dry-run first and refused when the dry run's bytes-processed estimate exceeds 1 GiB
(1073741824 bytes), with an error stating the estimate and the 1 GiB limit. The real query SHALL set
`maximumBytesBilled` to `1073741824`. Table-mode reads SHALL use the table-data read API, which bills no query bytes.
The cap SHALL NOT be configurable per source.

#### Scenario: An over-cap query is refused with its estimate
- **WHEN** the dry run reports 5 GiB processed
- **THEN** the read fails with an error naming about 5 GiB and the 1 GiB limit, and no real query is sent

#### Scenario: The real query carries the billing cap
- **WHEN** a query within the cap runs
- **THEN** the request BigQuery receives has `maximumBytesBilled: "1073741824"`, `useLegacySql: false`

### Requirement: Rows are capped, paged and truncation is reported
A read SHALL return at most the source's row cap (the same default and limits as a `sql` source), fetching pages by
`pageToken` until the cap plus one row is seen or no token remains, and SHALL report `truncated` when more rows exist,
in the same places a truncated `sql` read is reported (pipeline run `truncatedReads`, source sample `truncated`). A
query SHALL be given 30 seconds in total; a query still running then SHALL fail with a timeout message.

#### Scenario: A result over the cap is truncated and reported
- **WHEN** the row cap is 100 and BigQuery has 250 rows across three pages
- **THEN** the read returns 100 rows and reports truncated

#### Scenario: A slow query times out
- **WHEN** BigQuery reports the job incomplete for longer than 30 seconds
- **THEN** the read fails with a timeout message, not a 500

### Requirement: BigQuery types map to helio types
Result values SHALL map by BigQuery column type: `INT64`/`INTEGER` to `integer`; `FLOAT64`/`FLOAT`/`NUMERIC`/
`BIGNUMERIC` to `float`; `BOOL`/`BOOLEAN` to `boolean`; `TIMESTAMP` to `timestamp` (an ISO-8601 UTC string);
`DATE`, `DATETIME`, `TIME`, `STRING`, `BYTES` (base64), `GEOGRAPHY`, `JSON`, `RECORD`/`STRUCT` and `REPEATED`
columns to `string` (records and arrays as JSON text). A column is nullable when its mode is `NULLABLE`; a null
value SHALL be JSON `null`.

#### Scenario: Every scalar type maps as specified
- **WHEN** a result holds one column of each listed type, including a null in a `NULLABLE` column
- **THEN** the inferred schema and row values match the mapping above

### Requirement: Failures are envelopes, not server errors
An authentication failure (token exchange refused), a BigQuery API error, a guard or cap refusal, or a timeout SHALL
produce the fetch-error envelope on create and a read error on refresh, preview and pipeline runs, never a `500`.
Error text SHALL NOT include the key or an access token.

#### Scenario: Auth failure on create yields the envelope
- **WHEN** the token endpoint answers `400 invalid_grant` during a create
- **THEN** the response is `201` with a `fetchError` describing an authentication failure and no key material

### Requirement: A BigQuery source runs in a pipeline
A pipeline whose root is a `bigquery` source SHALL read it on run through the same rows-pool claim and row-cap path
as `sql` and `rest_api` roots, and the run's result SHALL contain the rows.

#### Scenario: Pipeline run over a BigQuery root returns rows
- **WHEN** a pipeline with a `bigquery` root is run and BigQuery answers with three rows
- **THEN** the run succeeds with those three rows

### Requirement: Create from the UI and from MCP
The Add source picker's "Google BigQuery" tile SHALL show a form with project id, a query/table mode choice, the
matching fields, an optional location, and the key (pasted or chosen as a `.json` file); saving SHALL create the
source. The MCP server SHALL expose `create_bigquery_data_source` with the same fields, returning the created source
and any `fetchError`, never the key.

#### Scenario: Form creates a source
- **WHEN** a user fills the BigQuery form in query mode, chooses a key file and saves
- **THEN** one `POST /api/sources` with `type: "bigquery"` is sent and the new source appears in the list

#### Scenario: MCP tool creates a source
- **WHEN** an agent calls `create_bigquery_data_source` with a project, a query and a key
- **THEN** the tool returns the created source with `hasServiceAccountKey: true` and no key text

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

### Requirement: Pages are sized to stay under the page limit
A BigQuery read SHALL ask for pages small enough that an ordinary result stays under the 8 MiB page limit. Once a reply
with rows has arrived, the next page SHALL ask for at most the number of rows that fit half the page limit at the
largest bytes per row of any reply so far (the reply's size on the wire divided by its rows), and never more than the
rows still wanted or 10,000. Until then, every request SHALL ask for at most the default row cap plus one (1,001) rows,
and a table-mode read SHALL ask for fewer when its schema's top-level column count says that many rows would not fit
half the page limit. Every page SHALL ask for at least one row. A page that is still over the page limit SHALL be refused with the page-limit read-limit
message, as before, and SHALL NOT be retried with a smaller size.

#### Scenario: A wide ordinary query result reads
- **WHEN** a query-mode read with a row cap of 25,000 reads a 50-column result of 8-character Latin-1 strings with more than 25,000
  rows, whose 10,000-row page would be over 8 MiB
- **THEN** the read returns 25,000 rows and reports truncated, and no reply BigQuery was asked for is over 8 MiB

#### Scenario: A wide ordinary table reads
- **WHEN** a table-mode read with a row cap of 25,000 reads the same 50-column table through the table-data API
- **THEN** the read returns 25,000 rows and reports truncated, and no reply BigQuery was asked for is over 8 MiB

#### Scenario: Small pages still meet the total limit
- **WHEN** a read in either mode receives many pages that each fit the page limit because they were sized small, and
  their rows together pass 192 MB
- **THEN** the read fails with the total-size message and requests no further page

#### Scenario: A default read is still one request
- **WHEN** a read with the default row cap of 1,000 reads a result of more than 1,001 rows in query mode, or in table
  mode from a table of at most 65 top-level columns
- **THEN** it sends one data request, as today

#### Scenario: A row too wide for any page is still refused
- **WHEN** BigQuery answers a one-row page that is larger than 8 MiB
- **THEN** the read fails with the page-limit read-limit message and sends no further request for that page

### Requirement: The row estimate is measured, with a margin
The price a BigQuery read charges for each held row against its 192 MB total and the shared source-rows pool SHALL be
at least 1.10 times the heap that row's built form was measured to retain, for every measured shape (narrow, wide,
numbers, timestamps, nulls, long text, nested, and the 50-column shapes), and SHALL NOT be lower than that. The 192 MB
total limit and the 8 MiB page limit SHALL NOT change.

#### Scenario: A 50-column, 25,000-row read fits the total
- **WHEN** a read in either mode holds 25,001 rows of 50 STRING columns of 8-character values whose characters are all
  at most U+00FF
- **THEN** their estimate is under 192 MB and the read succeeds

#### Scenario: Eight characters beyond Latin-1 meet the total
- **WHEN** a read in either mode holds 25,001 rows of 50 STRING columns of 8-character values that include a character
  above U+00FF
- **THEN** their estimate passes 192 MB and the read fails with the total-size message

#### Scenario: Nine-character values at 25,000 rows meet the total
- **WHEN** a read in either mode holds 25,001 rows of 50 STRING columns of 9-character values
- **THEN** their estimate passes 192 MB and the read fails with the total-size message, not the page-limit message

#### Scenario: A read really over the total is still refused
- **WHEN** a read in either mode holds rows of 50 columns of 100 characters each, whose estimate passes 192 MB
- **THEN** the read fails with the total-size message and requests no further page

#### Scenario: Every measured shape keeps the margin
- **WHEN** the heap measurement runs over every shape
- **THEN** each shape's estimate is at least 1.10 times its retained heap

### Requirement: The bigquerySource flag gates every entry point
A `bigquerySource` feature flag SHALL exist, off for every tier by default. While it is off for a caller: the `bigquery`
brand SHALL be absent from that caller's brand list and from the tile picker, including before the brand list loads;
create, infer and test SHALL answer `403` with code `FEATURE_OFF` before any key is parsed or stored; config edit SHALL
answer `403 FEATURE_OFF`. While it is off for a source's owner, every read of that source (preview, refresh, sample, and
manual, scheduled and automatic runs, in query and table mode) SHALL be refused with a curated message before the key is
decrypted and before any token or BigQuery request. The source, its stored rows and the Outputs built on it SHALL be kept.
Rename and delete SHALL stay allowed. A read whose owner's tier cannot be determined SHALL be refused. Because the key
cannot be stored without connector-secret encryption, the flag SHALL resolve off for every tier, with one warning naming
the missing setting names (never values), while `CONNECTOR_MASTER_KEY` or `CONNECTOR_MASTER_KEY_ID` is unset, even if
configured or overridden on.

#### Scenario: Default
- **WHEN** the backend starts with no `HELIO_FEATURE_FLAGS`
- **THEN** `bigquerySource` resolves off for free, beta and owner

#### Scenario: Flag on without secret storage is off
- **WHEN** `bigquerySource` is turned on for a tier but `CONNECTOR_MASTER_KEY` is unset
- **THEN** the flag resolves off for every tier and the startup log names the missing setting

#### Scenario: Flag off refuses create, infer and test
- **WHEN** a caller whose tier has `bigquerySource` off posts a `bigquery` source to create, infer or test, even with an
  unparseable key
- **THEN** the response is `403 FEATURE_OFF`, nothing is stored and no request leaves the server

#### Scenario: Flag off refuses a config edit
- **WHEN** a caller with `bigquerySource` off patches the config of their BigQuery source
- **THEN** the response is `403 FEATURE_OFF`

#### Scenario: Flag off refuses the reads of an existing source
- **WHEN** a stored `bigquery` source whose owner has `bigquerySource` off is previewed, refreshed or sampled
- **THEN** the response is `422` and its message contains "Google BigQuery is turned off for this account. The source and its data are kept.",
  the key is not decrypted and no request leaves the server

#### Scenario: A scheduled run while off keeps the stored result
- **WHEN** a scheduled run reads a `bigquery` source whose owner has `bigquerySource` off
- **THEN** the run fails with the turned-off message and the rows stored by the last good run are unchanged

#### Scenario: Rename and delete while off
- **WHEN** the owner of a stored `bigquery` source renames it and then deletes it with `bigquerySource` off
- **THEN** both succeed, and the source's encrypted key is deleted with it

#### Scenario: An agent creates a BigQuery source while off
- **WHEN** an agent calls `create_bigquery_data_source` for a user with `bigquerySource` off
- **THEN** the tool result is an error carrying the backend's refusal message and no source is created
