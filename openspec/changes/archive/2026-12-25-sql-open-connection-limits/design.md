## Context

Checked on d398d6561. `ConnectSockets` (in `SqlEgressSocketFactories.scala`) holds the raw sockets made for one
`SqlConnectorDriver.connect`; `SqlConnectDeadline` expires them at the limit. After a success the holder drops them, so
nothing can end a later step. `SqlRowReader` has its own 30 s deadline, which ends the connection with `conn.abort`.

Measured with both real drivers (pgjdbc 42.7.13, Connector/J 8.3.0) in HEL-2256's planning:
- Closing the RAW socket ends a blocked step at once on both. `conn.abort` over TLS does not return while a write is
  blocked (the server stopped reading), and in pgjdbc it does nothing once `close()` has started.
- Closing a streamed MySQL result sends `SET net_write_timeout=<old>` and waits for the answer. `SqlRowReader` does that
  after the read is FINISHED, when its own timer no longer acts.
- After a query timeout both drivers open a side connection through the same socket factory, and the query thread waits
  for it. In a read the reader's own deadline fires first and normally no cancel is opened.

## Goals / Non-Goals

**Goals:** ticket.md AC1 to AC5. **Non-Goals:** proposal.md's list.

## Decisions

**D1 The holder keeps the open connection's sockets.** After a successful connect `ConnectSockets` keeps its sockets in
a separate field that only `endOpen()` (new) closes. `expire()` still does nothing after a success, so the connect
deadline cannot touch an open connection. The holder also carries the step limit: `stepLimit`, a new last field of
`SqlReadCaps`, default `SqlOpenConnection.DefaultLimit` = 10 s, so specs inject short ones.

**D2 `SqlOpenConnection` (new file).** A synchronized `WeakHashMap` from the open `Connection` to its `ConnectSockets`,
filled by `connect` on success (neither driver's connection overrides `equals`, and a socket does not refer to its
connection, so an entry goes with its connection). It offers:
- `kill(conn)`: closes the raw sockets, then `conn.abort` (falling back to `close` after a
  driver error, as `SqlRowReader` does today). A connection that is not in the map (a spec's own) gets the abort only.
- `step(conn, atMost)(body)`: runs `body` on the calling thread. A task on `SqlConnectDeadline`'s one timer flips
  RUNNING to EXPIRED and hands `kill` to the abort pool; `body` ending flips RUNNING to DONE. One compare-and-set
  decides, so a finished step is never killed. Whatever an expired body returned or threw becomes `SqlStepLimitException`
  (the session reader and `SqlReadOnlyTxn` swallow or relabel driver errors); `VirtualMachineError` and control
  throwables pass through. The caller gets its thread back only when the driver has returned, so no claim is released by
  a timer.
- `cleanup(conn)(body)`: `SqlDriverCall.cleanup` as a step; an expiry counts as "do not reuse", with a value-free
  warning.
The step limit is found through the map (the holder's), else 10 s, so no call site passes it on. The abort pool moves
here from `SqlRowReader`, unchanged. No timeout is set on a socket or in a driver.

**D3 Where steps are used.** No step ever contains the query or its fetches.

| Step | Limit | When it runs out |
| --- | --- | --- |
| session mode, send check, `SqlReadOnlyTxn.begin` (`SqlClaimedRead.queryRows`), one step | 10 s | the read fails |
| result and statement close (`SqlRowReader`), one step | 10 s | the read's outcome stands |
| rollback and close after an unpooled read (`readOn`), one step | 10 s | the read's outcome stands |
| rollback and reset on return to the pool, one step | 10 s | outcome stands, connection closed |
| reset on borrow, with the close after a failed one, one step | 5 s | new connection (D4) |
| connection test: D5 | | |
| `SqlDriverCall.close` everywhere (pool sweep, eviction, shutdown included) | 10 s | nothing more to do |

Steps nest (a close inside a step): each has its own state, and a second `kill` finds everything closed. A killed
connection is not reused: its raw socket is closed, so the return reset fails, and `poisonsConnection` names
`SqlStepLimitException` so that a failed setup does not even try.

**D4 The borrow reset.** A firewall that silently dropped an idle connection is the ordinary case. The reset gets half
of the connection's step limit, at most what the borrow's deadline has left. Its time now counts in the borrow's
deadline: lookup, reset and new connection take 30 s or 15 s in all, and at least 10 s are left for the new connection
unless the lookup was slow too. Today such a reset has no limit, so nothing that works loses time; a healthy or refused
reset takes milliseconds. `SqlConnectDeadline.resumed` is then unused and removed.

**D5 The connection test.** `SqlConnectionProbe.test` gains a defaulted `caps`. It joins the `SqlConnectDeadline` already
running on its thread, as `connect` does, else starts one of `connectLimit` (15 s; production always starts one). It opens the connection under it, then runs two steps with what is left, at most 10 s each: session
check, `SELECT 1` and statement close; then rollback and close. The second one running out keeps the test's answer, as a
driver error there does today. `setQueryTimeout(10)` on the probe goes: the step bounds it, and a driver timeout would
open a cancel connection that could outlast the total.

**D6 `SqlRowReader` ends its connection with `kill`.** Length, states, messages and order stay. The deadline task hands
`kill` to the abort pool; the refusal paths call it inline, before the result is closed. Needed because `abort` alone can
wait for ever on a blocked TLS write, so a read would outlast its deadline. After an ordinary failure the reader's own
timer stays armed through the closes as today; the 10 s step ends a long drain earlier, on a connection that is then not
reused.

**D7 The cancel connection.** Both factories ask the holder for the sockets of this opening: `target.sockets.opening()`
returns a new `ConnectSockets` with a 10 s limit of its own on the shared timer once the connect has SUCCEEDED, and the
holder itself in every other state (running, failed, expired), so those behave as today. One factory call is one cancel connection (Connector/J loops over the validated addresses inside one call; pgjdbc
calls `createSocket` once), so all addresses share that limit and at the limit further ones are refused, by the
existing `hold` and `expire`. Which address is connected to, and every check, stay as they are. A directory login on a
cancel connection waits on a helper pool for up to 15 s today; it now waits for what is left of the cancel's limit.
`opening()` records that limit on the original holder; both login classes capture their protocol in `init(prot, cbh)`
and find the holder through its property set in the factory's existing pin map.
When a cancel fails, the statement goes on until its server answers or its own limits end it, as today; it only no longer
waits for the cancel connection.
`kill` leaves a cancel connection alone: it ends at its own limit. A read whose cancel is opened in the race with its
deadline therefore ends within 30 s plus 10 s.

**D8 Messages.** `SqlFailureMessage` and `SqlConnectionProbe` each get a case for `SqlStepLimitException`: "SQL execution
failed" and "SQL connection failed", as for any failed connection, with a warning that names the limit only.

## Risks / Trade-offs

- [A session setup or rollback that takes over 10 s works today and will fail the read, or drop the connection] The point
  of the ticket; in the PR text.
- [A step's timer hits a running query] D2's compare-and-set, D3's rule, and P3's long query guards.
- [File size] `SqlConnectorDriver.scala` is 379 lines and must stay under 400.

## Proof plan

Fixture: `SqlGateProxy` (new, test only): a loopback TCP proxy on port 0 in front of a real embedded PostgreSQL or the
existing `FakeMysqlServer`. It can go silent for good on a connection when the client's bytes contain a marker, silence
all open connections on demand, keep every later connection silent, and stop reading (its listening socket gets a small
receive buffer first, so a large write blocks). It counts accepted connections and records closes by the client. All limits are injected, 0.3 to 1 s; the total time of the new specs is reported.

P1 red first on unchanged production code, whole runner output kept; each case bounds itself with a short wait:
- session setup silent: mysql, `@@SESSION.sql_mode` (postgresql sends nothing there: its read-only `BEGIN` goes with the
  query, under the query's deadline);
- mysql silent on `SET net_write_timeout=60` after the last row: rows kept. Shows that `=600` was answered before;
- rollback silent, unpooled, both dialects: rows kept, client closed, claim back;
- pooled postgresql, return reset silent on `DISCARD ALL`: rows kept, nothing idle;
- pooled postgresql, idle connection silenced: the next read succeeds on a second connection, within the open limit;
- the same with every later connection silent too: the read fails at the one open limit, not at that plus the reset;
- connection test silent on `SELECT 1` and on any further connection, both dialects: one total limit, one connection
  accepted; and a connect that uses most of the limit leaves only the rest for the probe;
- cancel connection silent, both dialects, through `connect` plus a statement with its own `setQueryTimeout(1)` that ends
  by itself after about 3 s, as in `SqlDriverErrorCancelSpec`: a second connection was accepted and closed by the client
  at the limit, and the statement returned when its server answered (postgresql is red only against a limit shorter than
  pgjdbc's own 10 s);
- a mysql cancel over two addresses whose TCP connect never completes shares one limit. An address that accepts ends the
  driver's loop, so this drives the factory on a fresh thread with a registered `PropertySet` (as `SqlHostSeamCancelSpec`
  does), a holder whose connect succeeded, and one `SqlBlackHole` listed twice;
- a cancel's directory login ends with the cancel's limit;
- embedded PostgreSQL with TLS behind the proxy, which stops reading, and a query text of several MB: the read's
  deadline ends it, and so does a step around the same write.
P2 unit: `SqlOpenConnection` (finished step never killed, race; expired outcome replaced, whether returned or thrown;
errors that pass through; unregistered connection aborted); the holder (`expire` after success closes nothing, `endOpen`
closes, `opening` gives a new holder after success only: after a failed or expired connect a socket is treated as today);
a pool sweep over a connection whose `close` blocks until it is aborted ends; the probe sets no query timeout (a recording
statement); `poisonsConnection` is true for the new exception.
P3 guards, each shown failing by a mutation: a query and a slow fetch longer than the injected step and connect limits
succeed, on a new connection for both dialects and on a reused pooled one (postgresql); a statement's own timeout still
reaches the server's cancel; a healthy pooled connection is still reused; a step whose driver call returns only some time
after the limit (an injected connection) still holds the thread and the rows claim until it returns (C4).
P4 mutations, each red, one saved run each: each row of D3's table without its step; the step timer not cancelled and its
state ignored; the caller let go at the limit; `kill` without the raw close; the sockets not kept after success; `expire`
closing an open connection; `opening` giving a new holder after an expiry; borrow reset expiry thrown instead of
replaced; its time not counted; the probe's own full limit instead of what is left; the probe's query timeout put back;
the cancel without a limit; a limit per address; the cancel's login on its old limit; the poison case removed; a step
around the query.
P5 green without edits: every existing `Sql*Spec` (the egress guard specs above all), `ReadOnlySqlGuardCallSpec`,
`SourceRowsSqlSpec`, `ConnectionTestFailureWireSpec`, then the full backend suite in shards. A needed edit is a finding
to report, not to make.
P6 on the lane backend: connection test, inference and a run against the proxy, silent on a step, and against the lane
database without it. (Loopback is refused by the guard in a normal build; a local uncommitted line admits it.)

## Planner Notes

- Self-approved: 5 s for the borrow reset; counting it in the deadline; keeping a test's answer past a late cleanup; the
  reader's `kill` (without it the read's own limit does not hold over TLS).
- The cancel connection (D7) is a few lines on the existing holder, so the ticket is not split.
