## ADDED Requirements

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

## MODIFIED Requirements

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
