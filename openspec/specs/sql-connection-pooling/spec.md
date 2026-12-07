# sql-connection-pooling Specification

## Purpose
Saved PostgreSQL SQL sources reuse database connections across preview, refresh and pipeline-run reads, without weakening the read-only, egress and isolation guarantees every SQL read already has.

## Requirements

### Requirement: Saved postgresql sources reuse pooled connections
Preview, refresh, pipeline-run and source-sample (`GET /api/data-sources/:id/sample`, which reads through the pipeline engine's source load) reads of a SAVED SQL source whose dialect is `postgresql` SHALL obtain their connection from a pool belonging to that source, and SHALL return the connection to that pool after the read instead of closing it, so that consecutive reads of the same source reuse one physical connection. Reads of an unsaved config (schema inference, test-connection, create-time sampling, pipeline-proposal analysis) and every read of a `mysql`-dialect source SHALL keep opening one connection per read and closing it afterwards.

#### Scenario: Consecutive refreshes reuse one physical connection
- **WHEN** a saved postgresql source is refreshed twice in a row with no concurrent read
- **THEN** both refreshes run on the same physical database connection (same server backend process) and only one physical connection was opened

#### Scenario: Unsaved config is not pooled
- **WHEN** schema inference or test-connection runs for an unsaved postgresql config
- **THEN** a fresh connection is opened for that call and closed when it ends, and no pool is created

#### Scenario: mysql sources are not pooled
- **WHEN** a saved `mysql`-dialect source is previewed twice
- **THEN** each preview opens and closes its own connection

### Requirement: Pools never share a connection across sources or credentials
A pool SHALL belong to exactly one saved source (by source id and owner) and to exactly one connection fingerprint (dialect, host, port, database, user, password and TLS mode). Two different sources SHALL never receive a connection from the same pool, even when their connection configs are identical. When a source's connection fingerprint differs from the fingerprint its existing pool was created for, the existing pool SHALL be closed (with all its idle connections) before the read proceeds on a new pool. The fingerprint SHALL NOT expose the password in any log line, pool name or error message.

#### Scenario: Two sources with identical configs get separate connections
- **WHEN** two saved sources with byte-identical connection configs are each read once
- **THEN** each read runs on its own physical connection and neither connection is ever handed to the other source

#### Scenario: Credential change closes the old pool
- **WHEN** a saved source is read, its stored password changes, and it is read again
- **THEN** the second read does not reuse the first read's connection and the first connection is closed

#### Scenario: TLS mode change closes the old pool
- **WHEN** a saved source is read, its stored `tlsMode` changes, and it is read again
- **THEN** the second read does not reuse the first read's connection and the first connection is closed

### Requirement: Every borrow is reset and re-enters the read-only transaction
Before a pooled connection runs a query, the system SHALL roll back any transaction the connection still holds (without failing when none is open), reset the session to its connection-time state (session settings, roles, prepared statements, advisory locks and listeners), and then perform the same read-only transaction setup and driver send check a fresh connection receives. When a read ends, its read-only transaction SHALL be rolled back and the same session reset SHALL run before the connection is kept idle in the pool, so an idle pooled connection holds no transaction and no session lock on the database. A query SHALL never run on a pooled connection whose rollback, reset, or read-only setup failed, and a connection whose reset on return fails SHALL NOT be kept; such a connection SHALL be closed. Session state the reset cannot clear (for example the random-number seed or extension-held connections such as dblink) is confined to the one source, credential and owner the pool belongs to.

#### Scenario: Session settings do not leak to the next read
- **WHEN** a read of a pooled source changes a session-level setting (for example `SELECT set_config('search_path', 'other', false)`) and the source is read again on the same physical connection
- **THEN** the second read sees the connection-time value of that setting (the read-only transaction's rollback alone guarantees this)

#### Scenario: Advisory locks do not leak to the next read
- **WHEN** a read of a pooled source acquires a session advisory lock, and the source is read again on the same physical connection
- **THEN** the lock is no longer held when the second read's query runs

#### Scenario: An idle pooled connection holds no lock
- **WHEN** a read of a pooled source acquires a session advisory lock and the read returns
- **THEN** the lock is no longer held once the read has returned, while the connection sits idle in the pool

#### Scenario: A connection left mid-transaction is rolled back
- **WHEN** a pooled connection is returned while a transaction is open
- **THEN** that transaction is rolled back before the connection is reused, and the next read runs in a new read-only transaction

#### Scenario: A write is still refused on a reused connection
- **WHEN** the second read on a reused pooled connection attempts a write that bypasses the lexical guard
- **THEN** the database refuses it as a read-only transaction violation, exactly as on a fresh connection

#### Scenario: A failed reset discards the connection
- **WHEN** resetting a pooled connection fails
- **THEN** the connection is closed, the next read opens a new physical connection, and no query ran on the unreset connection

### Requirement: Every new physical connection is egress-checked; every borrow re-checks the host
Every new physical connection a pool opens SHALL go through the same connect path as an unpooled read: the config-shape check, the host egress check, and the connect-time check of the address the socket actually connects to. Every borrow, including one served by an idle pooled connection, SHALL re-run the config-shape check and the host egress check first; when either refuses, the read SHALL fail with the same curated refusal message an unpooled read gets and the source's pool SHALL be closed. A pooled connection SHALL never be kept beyond its maximum lifetime.

#### Scenario: A host that now resolves to a blocked address is refused on borrow
- **WHEN** a pooled source has an idle connection and its host now resolves to a blocked address
- **THEN** the next read is refused with the egress refusal message, the idle connection is closed, and no query is sent

#### Scenario: Pool growth is egress-checked at the socket
- **WHEN** a pool opens an additional physical connection and the connect-time address check refuses the address
- **THEN** the read fails with the egress refusal message and no TCP connection to that address is opened

### Requirement: Pools are bounded and released
Each pool SHALL retain at most a fixed number of idle connections, SHALL close an idle connection after a fixed idle timeout and any connection after a fixed maximum lifetime, and SHALL be closed entirely when it has had no borrow for a fixed pool idle timeout. The number of pools in one server process SHALL be capped; creating a pool beyond the cap SHALL first close the least-recently-used pool. Deleting a saved source on a server SHALL close that source's pool on that server. Server shutdown SHALL close every pool.

#### Scenario: Idle connections expire
- **WHEN** a pooled connection has been idle longer than the idle timeout
- **THEN** it is closed and the next read opens a new physical connection

#### Scenario: Pool count is capped
- **WHEN** more distinct saved sources are read than the pool cap
- **THEN** the number of live pools never exceeds the cap and the least-recently-used pool's connections are closed

#### Scenario: Deleting a source closes its pool
- **WHEN** a saved postgresql source with an idle pooled connection is deleted
- **THEN** that pooled connection is closed

#### Scenario: Concurrent reads beyond the retained size still run
- **WHEN** more concurrent reads of one source run than the pool retains
- **THEN** every read runs (no read waits for a pooled connection), and when they finish at most the retained number of connections stays open
