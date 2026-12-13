## Context

HEL-2088 (`openspec/changes/archive/2026-12-12-route-sql-host-resolution/`, D5) pins MySQL's query-cancel session through
`MysqlEgressSocketFactory.targetFor` (`SqlEgressSocketFactories.scala`): the original connect registers its
`ConnectTarget` in an identity `WeakHashMap` keyed by the session's `PropertySet`, and a factory with no thread-local
target (the cancel session) looks it up there. `SqlHostSeamCancelSpec` proves it only by calling the factory by hand on
a fresh thread (labelled UNIT-LEVEL). D5 named the end-to-end proof as "a fake server that handshakes, stalls a query and
accepts the `KILL QUERY` connection (extending `FakeMysql`/`FakeMysqlTlsServer`)".

Verified in mysql-connector-j 8.3.0 sources (`com/mysql/cj/CancelQueryTaskImpl.java:66-130`, the version `build.sbt`
pins): on timeout, with `queryTimeoutKillsConnection=false` (default), a NEW thread builds
`new NativeSession(hostInfo, session.getPropertySet())` (same `PropertySet` instance), runs a full `connect` (greeting,
HandshakeResponse, auth) with the original user/password/database, sends `COM_QUERY "KILL QUERY <origConnId>"` where
`origConnId` is the connection id the original greeting advertised, then `forceClose()`s it. Any failure is swallowed
into `caughtWhileCancelling`; the stalled statement only ends when the server answers it.

Existing helpers: `FakeMysqlTlsServer` (93 lines, greeting + one packet read, binds `127.0.0.1` only, serial accept
loop: it cannot serve a second concurrent connection) and `AcceptRecordingListener` (`testsupport`, binds any address,
records accepts, sentinel-based zero-accept assertion).

## Goals / Non-Goals

**Goals:** a real Connector/J query timeout through `SqlConnectorDriver.connect` whose cancel session is shown to
connect only to the validated address, with no real DNS, and a mutation that turns it red. Test code only.

**Non-Goals:** production code changes; TLS on the fake; `queryTimeoutKillsConnection`; a general-purpose MySQL fake.

## Decisions

**D1. A new test-only `FakeMysqlServer` (in `backend/src/test/scala/com/helio/testsupport/`), not an extension of
`FakeMysqlTlsServer`.** That class's serial accept loop and fixed bind cannot host two concurrent sessions; reshaping it
would touch `SqlTlsMysqlSpec`'s TLS cases for no gain. The new fake:
- binds a caller-given address (default `127.0.0.2`) on an ephemeral port; accepts on one daemon accept thread and
  serves each connection on its own daemon thread (tracked, so `close()` closes every socket and joins every thread with
  a bounded join);
- sends a protocol-10 greeting with a per-connection id (1, 2, ...) and the capabilities Connector/J requires without
  SSL (reuse `FakeMysqlTlsServer`'s flag set minus `CLIENT_SSL`), `mysql_native_password`, and answers the
  HandshakeResponse with OK (no password check);
- answers each `COM_QUERY` by a small table: the stall query (a configurable marker, e.g. `SELECT SLEEP(30)`) blocks
  that connection until it is killed or a bounded stall cap (default 15 s) expires; `KILL QUERY <n>` records
  `(connectionId, localAddress, n)`, answers OK, and releases connection `n` with ERR 1317 (`ER_QUERY_INTERRUPTED`,
  state `70100`) as a real server does; Connector/J's connect-time queries (the executor records which ones 8.3.0
  sends, with the property set `SqlConnectorDriver.connectionProperties` produces) get the minimal result set or OK they
  need; `COM_QUIT` closes; anything else gets an ERR so an unexpected packet fails loudly, not by hanging;
- every socket has `setSoTimeout` and every wait is bounded; the fake records every accepted connection's local and
  remote address for assertions.
Size budget: the fake must stay under ~400 lines (CONTRIBUTING.md). If a faithful fake measures past ~400 lines, or
the connect-time query set turns into a protocol rabbit hole, the executor STOPS and returns an `ESCALATION` with the
measured size and alternatives (see Risks); it does not push on or split a 600-line fake into files to dodge the limit.

**D2. The spec (`SqlHostSeamMysqlCancelSpec`, new file; `SqlHostSeamCancelSpec` keeps its unit-level cases and its
header comment is updated to point at the new spec).** One end-to-end case:
1. Start `FakeMysqlServer` on `127.0.0.2:<ephemeral>` and an `AcceptRecordingListener` on `127.0.0.1` at the SAME port
   (the HEL-2088 D6(a) pattern; if the port is taken, retry with a new fake port, bounded).
2. `SqlConnectorDriver.connect(SqlTestTls.insecure(SqlSourceConfig("mysql", "db.cancel-e2e.invalid", port, ...)),
   resolveHost = h => if (h == "db.cancel-e2e.invalid") Success(Array(127.0.0.2)) else Failure(...)` recording every
   name asked, isBlocked = permissive)`. The resolver is the only lookup: a `.invalid` name has no real DNS answer.
3. `stmt.setQueryTimeout(1)`; execute the stall query; assert it fails with Connector/J's timeout exception
   (`MySQLTimeoutException` / the SQLState the executor observes) in well under the stall cap (e.g. < 8 s).
4. Assert the fake saw exactly two connections, both on local address `127.0.0.2`, the second sent
   `KILL QUERY <id of the first>`; the `127.0.0.1` listener accepted nothing (sentinel check); the resolver was asked
   only for `db.cancel-e2e.invalid`, exactly once (the cancel session does no resolver call of its own either).
Every resource is stopped in `finally` by exact reference (connection, fake, listener).

**D3. Mutation (red, recorded, reverted).** In `MysqlEgressSocketFactory.targetFor`'s `None` branch, resolve
`InetAddress.getAllByName(hostname)` itself instead of the `PropertySet` lookup (the cancel session does its own lookup;
`targetFor` gains a host parameter only inside the mutation, or the mutation lives in `connect`). The `.invalid` name
fails real resolution, the cancel never arrives, the stall runs to its cap, and the spec goes red on the timing and on
the missing `KILL QUERY`. A second mutation: `targetFor`'s `None` branch refuses outright (drops the map lookup) —
also red. Both runs committed as `.txt` evidence before revert; the green run also committed.

**D4. Spec delta.** The `outbound-egress-guard` cancel scenario's proof-level NOTE changes from "UNIT level only" to a
real query timeout for both dialects (delta in this change).

**D5. Design-gate notes (skeptic-design-1, CONFIRM).** At the stall cap the fake answers the stalled query with an ERR
(not a close) so a red run ends deterministically and names the cause. A third mutation (the cancel session's target is
`127.0.0.1` at the pinned port) turns the `127.0.0.1` sentinel red, so it is a proven assertion, not an unfailable
guard. Each red `.txt` carries its exact mutation diff. The spec lives in
`backend/src/test/scala/com/helio/domain/connectors/`; the greeting capability flags are copied (the existing constant is
in that package's `FakeMysqlTlsServer`). The cancel session only connects and sends `KILL`, so connect-time queries come
from the first connection only.

## Risks / Trade-offs

- Connector/J 8.3.0's connect-time queries are the main size risk (`SELECT @@session.auto_increment_increment, ...`
  style variable fetch, `SET NAMES`, `SET character_set_results`, autocommit). Mitigation: answer every connect-time
  query generically (one-column/one-row or the exact columns asked, values from a small map) rather than per query.
  Alternatives to raise if it still grows past budget: (a) connection properties on the test's config only
  (e.g. `cacheServerConfiguration`, `useLocalSessionState`) — not available through `SqlConnectorDriver.connect` without a
  test seam, so this would need a production-signature change; (b) keep the unit-level proof and close the ticket with a
  measured "infeasible" note; (c) run a real MySQL via a container (no such infrastructure in CI today).
- Timing: the timeout is 1 s and the stall cap 15 s; the red signal is a large gap, not a tight bound.
- Binding `127.0.0.2` requires Linux loopback /8, already relied on by HEL-2088's specs.

## Planner Notes

Self-approved: test-only scope; new fake rather than extending `FakeMysqlTlsServer` (D1); keep the existing unit-level
cases. The ~400-line stop rule comes from the driver brief and CONTRIBUTING.md.
