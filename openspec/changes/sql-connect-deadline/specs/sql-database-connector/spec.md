## ADDED Requirements

### Requirement: Opening a SQL source connection has one deadline
Every connection opened to a SQL source's host, for `postgresql` and `mysql`, pooled or not, SHALL be opened under one deadline that covers the host lookup, TCP connect, TLS and
login, including any retry, fallback or further address the driver tries. Every read by the pipeline engine (run, dry run, pipeline preview, source sample) SHALL have 30 seconds; a
connection test, schema inference, source refresh and source preview SHALL have 15 seconds. The deadline covers opening the connection only: steps on a connection that is already
open, the connection test's probe included, keep their own limits. When the deadline passes, the socket SHALL be closed, no further connection SHALL be opened for that attempt, and the caller SHALL get the same curated error as for any
failed connection, never a TLS verification or egress refusal message. The thread and the rows-pool claim of a read SHALL be released only once the attempt has ended. The deadline
SHALL leave no time limit on the open connection, and SHALL NOT change which address is connected to. A host lookup cannot be aborted: the attempt SHALL still end at the deadline, and
an answer that arrives later SHALL NOT open a connection.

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
