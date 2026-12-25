## Context

Checked on a1e7600e2. `SqlConnectorDriver.connect` is the only place a source connection is opened; the read, inference, preview, run, connection test and pool paths all reach
it. It resolves the host, sets the pinned `ConnectTarget` on a thread-local and calls `DriverManager.getConnection` on the same thread. `ConnectTarget.sockets`
(`ConnectSockets`, HEL-2256 part one) holds the sockets made for one connect and closes them when the connect fails. `SqlPooledAccess.withConnection` does one more host lookup
of its own before that. `claimedRead` settles the rows claim when the blocking body ends.

Measured with both real drivers (pgjdbc 42.7.13, Connector/J 8.3.0) on loopback: closing the RAW socket from another thread makes `getConnection` return at once, whether it is
waiting in the TCP connect, TLS or login, and no second socket is opened. Two MySQL login steps do not wait on that socket: LDAP SASL computes a password key, Kerberos talks to
its key server. A prototype of D5 was run for both: with a 2 s limit `getConnection` returned at 2004 ms and 2003 ms.
pgjdbc has no such step that works for a SQL source: it refuses a scram iteration count above its own default of 100,000 (a few ms of work), and GSS fails at once.

## Goals / Non-Goals

**Goals:** ticket.md AC1 to AC7. **Non-Goals:** proposal.md's list.

## Decisions

**D1 Close our own raw socket; no driver timeout.** `loginTimeout` stays 0: another value moves pgjdbc's connect to a driver thread where the guard's thread-locals are unset. No
`socketTimeout`, `soTimeout` or `connectTimeout` is set: a server that sends slowly resets a per-read timeout, and one left on the connection would cut long queries (AC5).
Nothing the deadline does outlives it.

**D2 The deadline extends part one's holder.** `ConnectSockets` gains one state, EXPIRED, and `expire()`:
- `expire()`, called by a timer at the limit: if the connect has not ended, the state becomes EXPIRED and every held socket is closed (outside the lock).
- `hold(socket)` when EXPIRED: closes the socket and throws an `IOException` that is NOT a `SocketException` (Connector/J's address loop swallows `SocketException` and would try
  the next address). Under the one lock a socket is either held before the expiry, and closed by it, or refused after it. Both factories already call `hold` before
  `socket.connect`, so TCP connect, TLS, login, retries, fallback and failover are covered.
- `closingOnFailure`: a connection that arrives after EXPIRED is closed and the connect fails. After a success the holder keeps nothing and `expire()` does nothing, so an open
  connection and a later cancel are never touched.
- The connect stays on the calling thread, which returns only when the driver has returned. So the thread and the rows claim are released when the attempt has ended (AC3), never
  by a timer.

**D3 `SqlConnectDeadline` (new).** One object per attempt: when it ends, what is left, the timer (one shared daemon scheduler; the task only flips a state and closes sockets, and
is removed when the connect ends), and `lookup` (D4). `connect` uses the deadline already running on its thread, else starts one of `caps.connectLimit`. The running one is a
thread-local of its own, not one of the guard's; it is set only around the driver call and around the pool's `opener`, and restored on every exit, so no query runs with it set.
Failure order in `connect`: an egress refusal in the cause chain; then, if the deadline has passed or its exception is in the chain, `SqlConnectDeadlineException`; then
`SqlTls.classify`; then the failure itself. The deadline is before TLS because a socket closed in a handshake can look like a TLS failure, and the user must not be told the
certificate is bad.

**D4 Host lookup.** A lookup cannot be aborted. It runs on a helper pool (daemon threads that exit when idle, at most 64) and the calling thread waits for what is left of the
limit. At the limit the attempt fails, no socket exists and none is opened later; a late answer is dropped and only the helper thread stays busy until the OS gives up (HEL-2253
D7 has the same rule). A lookup still waiting for a free helper thread is removed when its limit passes. Running out of time is THROWN through `checkEgressHost` as
`SqlConnectDeadlineException`, never returned as a `Failure`: that would read "Egress refused", and the pooled path would discard the source's pool. The guard sees the same
answer in the same order; only the thread that asks the resolver changes.

**D5 Login steps that do not wait on our socket.** The driver property `authenticationPlugins` names two subclasses of Connector/J's own LDAP SASL and Kerberos plugins (measured:
they replace the built-in of the same protocol name; every other method is untouched). Each runs the driver's own step, unchanged, on a helper pool of its own (LDAP SASL
at most 16 threads, Kerberos at most 64; D4's is a third, so none can hold up another) and waits for what is left of the deadline. A step still waiting for a free thread is
removed when its limit passes and never starts afterwards; the caller gets the ordinary failed connection at its deadline. The step's own result or exception, `Error`s included, is passed on as it is. At
the limit the attempt fails like any other expired one.
- The LDAP SASL subclass first refuses a server message whose iteration count is above 10,000,000, so a step left behind ends soon. It reads the message without moving its position, splits it as the driver does, looks at every
  `i` attribute and parses the number with `Integer.parseInt`, as the driver does. Anything that does not parse (a mechanism name, a greeting's seed) goes to the driver untouched. RFC 7677 asks for at least 4,096; pgjdbc's own cap is 100,000. No login that works
  today is expected to be near it.
- A Kerberos step left behind ends when the JDK gives up on the key server. It holds one helper thread and no capacity.
- LDAP SASL with the GSSAPI mechanism fails at once today (it needs a JVM property the server does not set); that stays as it is.
- On a cancel session's thread no deadline is running; the step then waits at most 15 s.
- The helper runs with the caller's context class loader, which JAAS and SASL use to find their classes.
- No credential reaches a log or a message from here: the helper logs nothing, our own exceptions have fixed texts, and the driver's go the way every driver failure goes today.

**D6 One deadline for a pooled borrow.** `withConnection` gains a defaulted limit parameter and starts the deadline (or uses the one already running on its thread, as `connect`
does; nothing in production sets one before it) for its own host re-check; the time that took is subtracted from the limit of the later open. The
reset of an idle connection between the two is not part of opening one: it is not counted, so a borrow whose idle connection has gone bad still gets a new one, as today. The
registry's `opener` signature is unchanged; it finds the deadline through D3's thread-local. No connect or lookup runs under a pool or registry lock today, and that stays so.

**D7 The numbers.** `SqlReadCaps` gains `connectLimit` as a last field with a default of 15 s; `SqlReadCaps.engine` has 30 s and is the default of `fetchPooled` and `fetch`, which
serve every read of the pipeline engine: run, dry run, pipeline preview and source sample. The last two answer a waiting request, where the server's own 20 s answer comes first,
as it already does for a slow query there (the read's own limit is 30 s); telling them apart would need a new parameter through the engine for no change in what is held for
longer than a run holds it. 30 s is the house total for a SQL read: a paused serverless database can take 15 s or more to accept a login, and scheduled runs against one work today. 15 s, for the connection test, schema
inference, source refresh and source preview, lets the curated error arrive before the server's own 20 s answer. The constants live in `SqlConnectDeadline`, not in `SourceReadLimits.scala` (394 lines, and another open change
edits it). `testConnection` gets a second overload with `caps` so that specs can inject a short limit (it implements a trait method that already has
defaults).

**D8 What the user sees.** Today's messages and statuses for a failed connection: "SQL connection failed" for the test, "SQL execution failed" for inference, preview and refresh,
"Pipeline execution failed" for a run, and whatever a failed SQL read gives today on the pipeline preview and source sample routes. The server log gets a value-free warning with the limit (no host, user or driver text): `SqlFailureMessage` and
`SqlConnectionProbe` each get a case for the new exception, so its cause chain is not logged there. The connection test's 15 s covers opening the connection, not the probe.

**D9 File size.** `SqlConnectorDriver.scala` is at 397 lines. The claimed read (`runGuarded`, `claimedRead`, `queryRows`) moves to its own file first, behaviour unchanged, in a
commit of its own.

## Risks / Trade-offs

- [A database that takes longer than the limit to accept a login works today and will fail] The point of the ticket; stated in the PR text.
- [Steps on an open connection] See ticket.md, "Not in this part".
- [All helpers of one method busy] Further logins with that method wait inside their own deadline and fail at it. The other method and the password logins are not affected.
- [A real Kerberos login has never been run by us] The driver's own code runs unchanged; the proof shows that its request still reaches the key server.

## Proof plan

P1 red first on unchanged production code, whole runner output kept. Fakes: a TCP connect that never completes (a loopback server socket of the test's own, backlog filled); silent;
TLS answer then silence; TLS answer then a well-formed slow record; plaintext greeting then login silence; one byte at a time. For postgresql and mysql, verify and insecure where
it applies, through the read, inference and the connection test. Limits injected at 0.5 to 2 s; where main has no seam the red test bounds itself with a short wait. Each
asserts the exact message, the time, that the server saw the close, that no further connection is accepted afterwards, and that the rows pool is back to its full size (the
stalled TCP connect asserts the message, time and pool only). One case asserts that the claim is still held while the attempt has not ended.
P2 also red: a slow lookup (direct, and in the pooled path's own check: exact message, and the source's pool is kept); a late lookup opens nothing; an LDAP SASL step whose cost
ends by itself in a few seconds, and a Kerberos step with a silent key server of the test's own, each end at the limit.
With the change in place, with small injected pools: Kerberos helpers all busy, an LDAP SASL login still completes; a queued step whose limit passed never runs and its caller
gets the ordinary failure at its deadline. A password marker appears in no log line and no exception message or cause of a failed or expired LDAP SASL and Kerberos login.
Kerberos specs set a JVM-wide property for the test's own key server: restored afterwards, and no other suite may run beside them in that JVM.
P3 guards (green on main, each shown failing by a mutation): a complete LDAP SASL login (client proof checked, then a query) through the real `connect`, over TLS and in plaintext; the
password logins of both dialects (existing specs count; name them); a Kerberos login's request reaches the key server; several validated mysql addresses, all silent, share one
deadline; a stuck connect of one source does not delay a borrow of another; a query longer than an injected connect limit succeeds, on a new and on a pooled connection; a real
certificate failure still gets the TLS message; a statement's own query timeout still reaches the server's cancel (`SqlHostSeam*CancelSpec`, `SqlDriverErrorCancelSpec`).
P4 mutations, each red, one saved run each: `hold` ignoring EXPIRED; `hold` throwing `SocketException`; `expire()` still closing after success (reddened by the long query); a late
connection returned instead of closed; TLS classified before the deadline; `loginTimeout` non-zero (the guard specs catch it); the claim released at the deadline by a timer; a
lookup timeout returned as a `Failure`; the pooled path's own check outside the deadline; the thread-local left set for the body (asserted from inside the body);
`authenticationPlugins` removed; either login class switched off, or named in a
disabled list (both redden that guard); the iteration cap removed; one shared pool for
both methods; an expired queued step not removed; the engine entries on 15 s.
P5 unchanged and green without edits: every existing `Sql*Spec`, `SourceRowsSqlSpec`, `ConnectionTestFailureWireSpec`, then the full backend suite in shards. One
assertion is edited, by the driver session's ruling: `SqlDriverErrorGuardSpec` "switch off no mysql login method" expects exactly D5's two classes in `authenticationPlugins`; the other
three keys stay unset. Any other needed edit is a finding to report. New constructor and method parameters have defaults.
P6 against a running lane backend: the connection test, inference and a pipeline run on a silent loopback server end at 15, 15 and 30 s with D8's messages, and a source on a
real database still works. (Loopback destinations are refused by the guard in a normal build; the executor uses the same local-only arrangement as part one's P6 and commits
none of it.)

## Planner Notes

- Self-approved: the numbers (given to the owner earlier), the iteration cap (asked for by the driver session), D5, D7's place for the constants.
- Test factories that extend Connector/J's `StandardSocketFactory` must not name their port `port`: the inherited field (3306) wins.
- No gate-chain file is touched.
