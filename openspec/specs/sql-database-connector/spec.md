# sql-database-connector Specification

## Purpose
PostgreSQL and MySQL connector that executes a stored query via JDBC, infers schema, and registers a DataType. Covers create, preview, refresh, DDL/DML rejection, password masking, and the frontend SQL tab in AddSourceModal.

## Requirements

### Requirement: Create a SQL data source
The backend SHALL expose `POST /api/sources` accepting `source_type: "sql"` with a `config` object
containing `dialect` (`"postgresql"` or `"mysql"`), `host`, `port`, `database`, `user`,
`password`, and `query`. On success it SHALL open a JDBC connection, execute the query, sample up
to 100 rows, infer schema via `SchemaInferenceEngine.fromJson`, insert a `DataSource`, and insert
the source's inferred schema. The response SHALL include `fetchError` if the connection or query fails.
Passwords SHALL be masked as `"***"` in all response objects.

#### Scenario: Successful creation registers DataType
- **WHEN** `POST /api/sources` is called with `source_type: "sql"` and a valid config pointing to a reachable database
- **THEN** the response is 201 with the created DataSource (password masked) and a linked inferred schema in the registry

#### Scenario: Creation succeeds even when connection fails
- **WHEN** `POST /api/sources` is called but the database is unreachable or credentials are wrong
- **THEN** the response is 201 with the DataSource and a non-null `fetchError`; no inferred schema is registered

#### Scenario: Missing required config field returns 400
- **WHEN** `POST /api/sources` is called with `source_type: "sql"` but `host` is absent
- **THEN** the response is 400 with a descriptive error

### Requirement: DDL/DML keyword rejection
The backend SHALL reject any SQL query containing DDL or DML keywords
(`CREATE`, `DROP`, `ALTER`, `DELETE`, `INSERT`, `UPDATE`, `TRUNCATE`) with a 400 error before
opening a JDBC connection. The check SHALL be case-insensitive and SHALL match whole words.

#### Scenario: SELECT query is accepted
- **WHEN** the query is `SELECT id, name FROM users`
- **THEN** the request proceeds without a 400 error

#### Scenario: DELETE query is rejected
- **WHEN** the query contains the word `DELETE`
- **THEN** the response is 400 with an error explaining that DDL/DML is not permitted

#### Scenario: CREATE keyword in query is rejected
- **WHEN** the query contains `CREATE TABLE foo`
- **THEN** the response is 400 before any database connection is opened

#### Scenario: Keyword embedded in identifier is not rejected
- **WHEN** the query is `SELECT updated_at FROM events` (keyword `UPDATE` is a substring)
- **THEN** the request is not rejected by the DDL/DML check

### Requirement: Infer SQL schema without persisting
The backend SHALL expose `POST /api/sources/infer` accepting `source_type: "sql"` with the same
config shape. It SHALL apply the DDL/DML check, open a JDBC connection, execute the query, sample
up to 100 rows, and return `InferredSchemaResponse`. No `DataSource` or inferred schema is written.

#### Scenario: Valid config returns inferred fields
- **WHEN** `POST /api/sources/infer` is called with a reachable SQL config
- **THEN** the response is 200 with `{"fields": [...]}` containing inferred column types

#### Scenario: Connection failure returns 502
- **WHEN** `POST /api/sources/infer` is called but the database is unreachable
- **THEN** the response is 502 with `{"error": "..."}` describing the failure

#### Scenario: DDL/DML in infer query returns 400
- **WHEN** `POST /api/sources/infer` is called with a query containing `DROP TABLE users`
- **THEN** the response is 400 before any JDBC connection is opened

### Requirement: Preview a SQL data source
The backend SHALL expose `GET /api/sources/:id/preview` which looks up the `DataSource`, obtains a
JDBC connection as the `sql-connection-pooling` capability specifies (a pooled connection for a saved
`postgresql` source, otherwise one opened and closed for this read), executes the stored query, and
returns at most 10 rows as a JSON array under `{"rows": [...]}`. No records are created or modified.
The JDBC statement SHALL use `setMaxRows(10)`.

#### Scenario: Preview returns up to 10 rows
- **WHEN** `GET /api/sources/:id/preview` is called for a SQL source whose query returns more than 10 rows
- **THEN** the response is 200 with a `rows` array containing exactly 10 elements

#### Scenario: Preview on non-existent source returns 404
- **WHEN** `GET /api/sources/:id/preview` is called with an unknown id
- **THEN** the response is 404

#### Scenario: Connection failure on preview returns 502
- **WHEN** `GET /api/sources/:id/preview` is called but the database is unreachable
- **THEN** the response is 502 with a descriptive error

### Requirement: Refresh a SQL data source
The backend SHALL expose `POST /api/sources/:id/refresh` which obtains a JDBC connection as the
`sql-connection-pooling` capability specifies (a pooled connection for a saved `postgresql` source,
otherwise one opened and closed for this read), re-executes the query, re-infers schema, and updates
the source's inferred schema fields (incrementing version). If no inferred schema exists yet, a new
one SHALL be created.

#### Scenario: Successful refresh updates DataType
- **WHEN** `POST /api/sources/:id/refresh` is called for an existing SQL source
- **THEN** the response is 200 with the updated inferred schema; version is incremented by 1

#### Scenario: Refresh on non-existent source returns 404
- **WHEN** `POST /api/sources/:id/refresh` is called with an unknown id
- **THEN** the response is 404

#### Scenario: Connection failure on refresh returns 502
- **WHEN** `POST /api/sources/:id/refresh` is called but the database is unreachable
- **THEN** the response is 502; the existing inferred schema is unchanged

### Requirement: Password is never returned in API responses
All API responses involving a SQL DataSource SHALL replace the `password` field in the config
with `"***"`. The plaintext password is stored as-is in the `data_sources.config` JSONB column.

#### Scenario: Create response masks password
- **WHEN** `POST /api/sources` succeeds with a SQL config
- **THEN** the response `config.password` is `"***"`, not the original value

#### Scenario: Infer response does not expose password
- **WHEN** `POST /api/sources/infer` is called
- **THEN** the response body contains no plaintext password

### Requirement: Frontend SQL Database tab
`AddSourceModal` SHALL include a **SQL Database** tab with fields: dialect selector
(`PostgreSQL` / `MySQL`), host (text), port (number, defaults 5432/3306 by dialect), database
(text), username (text), password (masked `<input type="password">`), and query (`<textarea>`).
An **"Infer schema"** button SHALL call `POST /api/sources/infer` with `source_type: "sql"` and
display the inferred schema preview; "Create source" SHALL remain disabled until this call
succeeds. Connection errors from this call SHALL surface as inline error messages. A separate
**"Test connection"** button SHALL call `POST /api/sources/test` with `source_type: "sql"` and
display a pending/success/error result — this is a lightweight pre-flight check independent of
schema inference; it SHALL NOT populate the schema preview and SHALL NOT affect "Create source"'s
disabled state. On save, the modal SHALL call `POST /api/sources` with `source_type: "sql"`.

#### Scenario: Infer schema shows schema preview
- **WHEN** the user fills in all SQL fields and clicks "Infer schema"
- **THEN** the inferred fields are displayed in the modal before the user saves

#### Scenario: Infer schema error shown inline
- **WHEN** "Infer schema" is clicked but the backend returns a 502
- **THEN** an inline error message is displayed in the modal; no toast or navigation occurs

#### Scenario: Test connection succeeds independently of schema inference
- **WHEN** the user fills in all SQL fields and clicks "Test connection"
- **THEN** a success indicator is displayed and the schema preview / "Create source" disabled state
  are unaffected

#### Scenario: Test connection error shown inline
- **WHEN** "Test connection" is clicked and the backend returns `{ "ok": false, "error": "..." }`
- **THEN** the curated error message is displayed inline via `InlineError`; no toast or navigation
  occurs, and the schema preview / "Create source" disabled state are unaffected

#### Scenario: Port defaults by dialect
- **WHEN** the user selects PostgreSQL dialect
- **THEN** the port field defaults to 5432
- **WHEN** the user selects MySQL dialect
- **THEN** the port field defaults to 3306

#### Scenario: Password field is masked
- **WHEN** the SQL tab is displayed
- **THEN** the password input is rendered as `type="password"` so the value is not visible

### Requirement: SQL destinations are egress-guarded
Creating a SQL data source, and opening a JDBC connection for any SQL operation, SHALL refuse a host whose resolved
address falls in blocked address space. The connect-time check SHALL be the enforcement boundary and SHALL apply to
every SQL operation — preview, refresh, schema inference, connection test, and pipeline execution — because a persisted
host is re-resolved on each use. A host that merely fails to resolve SHALL NOT block creation, but SHALL be refused at
connect time.

#### Scenario: Creating a SQL data source with an internal host is rejected
- **WHEN** a SQL data source is created with a host resolving to loopback, link-local, or private address space
- **THEN** the request is rejected
- **AND** no data source is persisted

#### Scenario: Every SQL operation is guarded, not just creation
- **WHEN** a persisted SQL data source's host resolves to blocked address space at the time it is used
- **THEN** the operation is refused before any JDBC connection is opened

#### Scenario: An unresolvable host is creatable but not connectable
- **WHEN** a SQL data source names a host that does not currently resolve
- **THEN** creation succeeds
- **AND** a later attempt to connect is refused

#### Scenario: A legitimate external database host still works
- **WHEN** a SQL data source names a host resolving to a public address
- **THEN** the connection proceeds unchanged

### Requirement: SQL Database tab shows least-privilege role guidance
The **SQL Database** tab of `AddSourceModal` SHALL show help text telling the user to connect with a dedicated read-only database role: SELECT-only grants, not a superuser, and without file-writing or server-program privileges. The help text SHALL name the repository role guide (`docs/sql-source-roles.md`) that lists the per-dialect privileges to withhold.

#### Scenario: Role guidance is visible on the SQL tab
- **WHEN** the SQL Database tab is displayed
- **THEN** help text recommending a dedicated read-only, SELECT-only role is visible near the user and password fields

### Requirement: Driver errors become an ordinary connection failure
Any error a database driver raises while a SQL source is being used (connecting, reading, cancelling, rolling back or closing) SHALL
be handled as an ordinary failure on every path: connection test, schema inference, preview, refresh and pipeline run. The caller
SHALL get the same curated error as for any failed connection or read, the thread, the socket and the read's rows-pool claim SHALL be
released, and the connection SHALL NOT be reused. An error raised only while cleaning up after a finished read SHALL NOT fail the
read. Failures of the runtime itself (memory, stack) SHALL NOT be handled this way.

#### Scenario: A driver error while connecting
- **WHEN** the database driver raises an error while a SQL source connects, through any of these paths
- **THEN** the caller gets the curated error, the socket is closed and the rows-pool claim is released

#### Scenario: A driver error during a read
- **WHEN** the database driver raises an error while a read's query runs or its rows are received
- **THEN** the read fails with the curated error, its claim is released, and its connection is closed and not kept in a pool

#### Scenario: A driver error while cleaning up
- **WHEN** the database driver raises an error during the rollback, session reset or close after a read's rows were received
- **THEN** the read succeeds with its rows, the remaining cleanup steps still run, and the connection is not reused

#### Scenario: Password logins are unchanged
- **WHEN** a SQL source connects to a server that asks for a login method that worked before
- **THEN** the connection is made as before

### Requirement: Opening a SQL source connection has one deadline
Every connection opened to a SQL source's host, for `postgresql` and `mysql`, pooled or not, SHALL be opened under one
deadline that covers the host lookup, TCP connect, TLS and login, including any retry, fallback or further address the
driver tries, and for a pooled borrow the reset of an idle connection before it. Every read by the pipeline engine (run,
dry run, pipeline preview, source sample) SHALL have 30 seconds; a connection test, schema inference, source refresh and
source preview SHALL have 15 seconds. For the connection test the 15 seconds are one total limit that also covers its
query and closing the connection. Otherwise the deadline covers opening the connection only: steps on a connection that
is already open have their own limit. When the deadline passes, the socket SHALL be closed, no further connection SHALL
be opened for that attempt, and the caller SHALL get the same curated error as for any failed connection, never a TLS
verification or egress refusal message. The thread and the rows-pool claim of a read SHALL be released only once the
attempt has ended. The deadline SHALL leave no time limit on the open connection, and SHALL NOT change which address is
connected to. A host lookup cannot be aborted: the attempt SHALL still end at the deadline, and an answer that arrives
later SHALL NOT open a connection.

#### Scenario: The server never answers
- **WHEN** a server accepts the TCP connection of a SQL read, inference or connection test and never sends a byte
- **THEN** the caller gets the curated error at the deadline, the server sees the connection close, and no further connection is opened for that attempt

#### Scenario: The TCP connect never completes
- **WHEN** the TCP connection to a SQL source's host is neither accepted nor refused
- **THEN** the caller gets the curated error at the deadline, for either supported dialect

#### Scenario: The server stalls inside TLS or login
- **WHEN** a server answers the TLS request, or sends its greeting, and then goes silent or sends one byte at a time
- **THEN** the caller gets the curated error at the one deadline and the server sees the connection close

#### Scenario: Capacity is held until the attempt ends
- **WHEN** a SQL read's connection attempt passes its deadline
- **THEN** the read's rows-pool claim is released after the attempt has ended, and the pool is then back to its full size

#### Scenario: The host lookup is slow
- **WHEN** the host lookup has not answered by the deadline, including the host re-check of a pooled borrow
- **THEN** the caller gets the curated error at the deadline, the source's pool is kept, and no connection is opened when the lookup answers later

#### Scenario: Several addresses share one deadline
- **WHEN** a `mysql` source's host has several validated addresses and each accepts and stays silent
- **THEN** the whole attempt ends at the one deadline

#### Scenario: A long query is not cut
- **WHEN** a query takes longer than the connection deadline but less than the read's own time limit
- **THEN** the read succeeds, on a new connection and on a reused pooled one

#### Scenario: The connection test's query gets no answer
- **WHEN** a server completes the login of a connection test and does not answer its query, or any further connection
- **THEN** the test answers "SQL connection failed" no later than its one limit, counted from the start of the test, and the server sees the connection close

### Requirement: The connection deadline keeps every working login method
Every login method that works for a SQL source SHALL keep working under the connection deadline, including `mysql` LDAP SASL. A login step that does not wait on the connection itself
SHALL NOT hold the attempt past its deadline. An LDAP SASL server that asks for more than 10,000,000 iterations SHALL be treated as a failed connection.
Login steps left behind by one login method SHALL NOT delay another method's logins.

#### Scenario: A directory login
- **WHEN** a `mysql` server asks for an LDAP SASL login with an ordinary iteration count
- **THEN** the login completes and queries run as before

#### Scenario: A login step that does not finish in time
- **WHEN** a login step waits on something other than the connection and has not finished by the deadline
- **THEN** the caller gets the curated error at the deadline and the server sees the connection close

### Requirement: Steps on an open SQL source connection have a common limit
Every step Helio runs on an open SQL source connection other than the query and its fetches SHALL end within 10 seconds,
for `postgresql` and `mysql`: reading the session mode and starting the read-only transaction, closing the result and
statement, rollback, closing the connection, and the pool's reset on return. The pool's reset on borrow SHALL end within
5 seconds. A connection a driver opens to cancel a query SHALL end within 10 seconds, all addresses it tries and its
login included. A connection whose step ran out of time SHALL be closed and SHALL NOT be reused. When session setup runs
out of time, the caller SHALL get the same curated error as for any failed SQL read. A read's thread and rows-pool claim
SHALL be released only once the step has ended. The query SHALL keep its own time limit, also when the connection is
encrypted and the server has stopped reading (a cancel connection opened just before that limit can add its own 10
seconds), and no step's limit SHALL end a query.

#### Scenario: A driver call returns late
- **WHEN** a step's limit has passed and the driver call has not returned yet
- **THEN** the read keeps its thread and its rows-pool claim until the call returns

#### Scenario: The server goes silent during session setup
- **WHEN** a server completes the login and does not answer the session check
- **THEN** the read fails with "SQL execution failed" within 10 seconds, the server sees the connection close, and the
  rows pool is back to its full size

#### Scenario: The server goes silent after the last row
- **WHEN** a server has sent every row and does not answer the result close, the rollback or the reset on return
- **THEN** the read returns its rows within 10 seconds more per step, and the connection is closed and not reused

#### Scenario: An idle pooled connection no longer answers
- **WHEN** a pooled connection was dropped without notice while idle and its source is read again
- **THEN** the read runs on a new connection, within the read's limit for opening one

#### Scenario: The cancel connection gets no answer
- **WHEN** a statement's own timeout makes the driver open a cancel connection and the server stays silent on it
- **THEN** the cancel connection is closed within 10 seconds, and the statement no longer waits for it

#### Scenario: A query longer than the step limit
- **WHEN** a query or its fetches take longer than the step limit but less than the read's own time limit
- **THEN** the read succeeds, on a new connection and on a reused pooled one

### Requirement: A SQL number that is not finite is read as null
A value in a floating-point or numeric column that is NaN, positive or negative infinity, or too large for a double
SHALL be read as null, and SHALL NOT fail the read. Schema detection, the source preview, the refresh, the pipeline sample
and a run SHALL all read it so. Every other value of the row, and every other row, SHALL be read as without it.

#### Scenario: NaN and infinity from PostgreSQL
- **WHEN** a PostgreSQL source's query answers `NaN`, `Infinity` and `-Infinity` in `float4`, `float8` and `numeric` columns, beside rows of ordinary numbers
- **THEN** the preview and a run hold every row, null in the place of each of those values, and the ordinary numbers unchanged

#### Scenario: The column's type
- **WHEN** schema detection reads a column with ordinary decimals and a `NaN`
- **THEN** the column is a `float` that can be empty
