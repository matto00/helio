## Why

Opening a SQL source connection has one time limit (HEL-2256). The steps Helio runs on the open connection around the
query do not, so a server that stops answering there keeps the read open.

## What Changes

- Every step on an open SQL source connection other than the query itself ends within 10 s: session setup, closing the
  result and statement, rollback, closing the connection, and the pool's resets. The connection is then closed and not
  reused.
- A read that has all its rows keeps them when a later step runs out of time.
- A pooled connection whose reset does not finish within 5 s is replaced by a new one, inside the limit for opening it.
- The connection test has one limit of 15 s for the connect and its query together.
- The connection a driver opens to cancel a query ends within 10 s.
- The query keeps its own 30 s limit. No API, schema, frontend, dependency or migration change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `sql-database-connector`: a common limit for steps on an open connection; one total limit for the connection test.

## Impact

`backend/src/main/scala/com/helio/domain/connectors/Sql*.scala` and that folder's README.

## Non-goals

- The query's own time limit, and which hosts may be reached.
- The host check when a source is created or edited (it opens no connection).
- Other outbound clients.
