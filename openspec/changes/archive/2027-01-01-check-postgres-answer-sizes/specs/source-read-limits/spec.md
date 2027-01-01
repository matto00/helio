## ADDED Requirements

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
