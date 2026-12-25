# HEL-2264: Steps on an open SQL source connection have no common time limit

## Description

HEL-2256 gives opening a SQL source connection one deadline. After the login, some steps Helio runs around the query
still have no limit, or only the driver's own. A server that stops answering at that point keeps the read, its thread
and its rows claim open.

Steps without a common limit:
- reading the session mode and starting the read-only transaction
- closing the result and statement after the last row
- rollback, and closing the connection
- the pool's reset when a connection is borrowed or returned
- the connection test's own query
- the driver's query-cancel connection

## Acceptance Criteria

- AC1 Each step ends within about 10 seconds. The connection is then closed and not reused.
- AC2 A read that already has all its rows keeps them.
- AC3 A borrow reset that runs out of time gets a new connection instead of failing the read.
- AC4 The connection test has one total limit covering the connect and its query.
- AC5 The query's own 30-second deadline does not change, and long queries that work today still work.

Scope from the driver session: PostgreSQL and MySQL; the egress guard is unchanged and its specs are not edited; no
migration, no frontend change; extend the mechanism of HEL-2256 instead of adding a second one beside it.
