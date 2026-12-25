## Why

Opening a SQL source connection has no overall time limit (HEL-2256, second part).

## What Changes

- One deadline covers the host lookup, TCP connect, TLS and login of every SQL source connection, pooled or not: 30 s for the pipeline engine's reads (run, dry run,
  pipeline preview, source sample), 15 s for the connection test, schema inference, source refresh and source preview.
- When it passes, the connection is closed and the user sees the existing message for a failed connection.
- A database that needs longer than the limit to accept a login works today and will stop working.
- Every login method that works today keeps working. MySQL LDAP SASL logins get a limit of 10,000,000 on the server's iteration count.
- No API, schema, frontend, dependency or migration change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `sql-database-connector`: a requirement that opening a connection has one deadline.

## Impact

`backend/src/main/scala/com/helio/domain/connectors/Sql*.scala`.

## Non-goals

- Steps on a connection that is already open. They keep today's limits; separate follow-up. One exception: an LDAP SASL or Kerberos login on a query's cancel
  connection follows the login rules of this change.
- The host check when a source is created or edited (it opens no connection).
- Other outbound clients (HEL-2253 and its follow-ups).
