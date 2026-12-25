# HEL-2256: One deadline for opening a SQL source connection (second of two parts)

## Description

Opening a SQL source connection has no overall time limit. This part of HEL-2256 adds one deadline that covers the host lookup, the TCP connect, TLS and the login, for
PostgreSQL and MySQL. The first part (driver errors, PR #1582) is merged. Limits: 30 s for every read by the pipeline engine (run,
dry run, pipeline preview, source sample), 15 s for the connection test, schema inference, source refresh and source preview.

## Acceptance Criteria

- AC1: one deadline covers host lookup, TCP connect, TLS and login for PostgreSQL and MySQL, for reads, the connection test and schema inference.
- AC2: a server that answers the TLS request and then stalls is covered too.
- AC3: when the deadline passes, the user gets the existing curated error, the socket is really closed, and the thread and rows-pool claim are released only once the attempt has
  ended.
- AC4: the egress guard is unchanged: it still pins the connection to the checked address, and `loginTimeout=0` stays, because the guard's connect hook relies on thread-locals.
- AC5: long-running queries that work today still work.
- AC6: tests are red first against a silent local server, with short injected deadlines.
- AC7: every login method that works today still works, MySQL LDAP SASL included. A login that finishes within the limit is not refused.

## Not in this part

Steps on a connection that is already open. They keep the limits they have today and are a separate follow-up. In particular the connection test's 15 s covers opening its
connection, not the whole test.
