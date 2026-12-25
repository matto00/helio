## ADDED Requirements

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
