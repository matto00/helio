## Why

A SQL source read has limits on what it may hold. For a PostgreSQL source, Helio should check the sizes stated in an
answer against those limits before the driver reads the data, in one place of its own.

## What Changes

- The socket factories Helio already gives the PostgreSQL driver return a stream that checks each message's stated size,
  and each cell's, as the bytes pass. It does so before and after login, plain and over TLS.
- The 32 MiB limit of one batch of rows is counted there, with the same count and the same message as now.
- What a read holds above its reserve is counted in the rows pool at its real size.
- Testing a connection runs under a small limit of its own (1 MiB).
- Array columns always arrive as text, as they already do in Helio's reads.
- The PostgreSQL driver goes from 42.7.13 to 42.7.15.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `source-read-limits`: a PostgreSQL source's answer is checked before it is read; a connection test has its own limit.

## Impact

- `backend/src/main/scala/com/helio/domain/connectors/`: new `PgAnswer*` files; small edits in `SqlTls.scala`,
  `SqlEgressSocketFactories.scala`, `SqlConnectorDriver.scala`, `SqlClaimedRead.scala`, `SqlSyncRead.scala`, `SqlPooledAccess.scala`, `SqlOpenConnection.scala`, `SourceRowsPool.scala`, `SqlDriverSendCheck.scala` (comment), `README.md`.
- `SourceReadLimits.scala`: the new constants. `backend/build.sbt`: the driver version.
- No API, schema, migration or frontend change. No new user-facing text.

## Non-goals

- MySQL sources (HEL-2347), a feature flag, a separate process.
- Helio's connection to its own database, apart from the driver version.
- `SqlRowReader.scala`.
