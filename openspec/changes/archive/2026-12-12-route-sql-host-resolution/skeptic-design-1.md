## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a2eb694eabe5aae34a005e36ad8c80ccac61ef34. The planning artifacts are uncommitted files in the change dir.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/sql-host-resolver-seam/HEL-2088`.
- **pgjdbc 42.7.13 claims (design Context, D3, D5):** confirmed.
  - `PGStream.createSocket` lines 267-270 construct `new InetSocketAddress(hostSpec.getHost(), port)` and then call `socket.connect(address, timeout)`. The eager lookup only happens when `HostSpec.shouldResolve()` (HostSpec.java:65) is true, which it is whenever no `socksProxyHost` system property is set.
  - `MakeSSL.java:40-41,88,94` wraps the socket and verifies the host using `hostSpec.getHost()`.
  - `ConnectionFactoryImpl.java:336` (extracted from the coursier sources jar) calls `SocketFactoryFactory.getSocketFactory(info)`, so a new factory instance is created for each connection, on the thread that connects.
- **Connector/J 8.3.0 claims (D4):** confirmed. `StandardSocketFactory.connect` (lines 116-175) calls `InetAddress.getAllByName(this.host)`, then loops over the results with `createSocket`/`configureSocket`/`bind`/`connect(getRealTimeout)`, falls through to the next address on a `SocketException`, and sets `sslSocket = rawSocket`. All the members it uses are `protected` (lines 50-68, 77, 94, 209, 227). `ExportControlled.java:205,219-221` uses `socketConnection.getHost()` for TLS.
- **The design's claim that every connect goes through `SqlConnectorDriver.connect`:** true for *opening* a connection, but false for every TCP socket a driver opens. Evidence:
  - The only `DriverManager.getConnection` calls in main are `SqlConnectorDriver.scala:161` and `PipelineRunNotifyBus.scala:187`. The second is the app's own DB, which is out of scope.
  - The pool opener (`SqlPoolRegistry.scala:26-27`) runs `connect` on the thread that borrows. Execute, fetch, infer, preview, refresh and `testConnection` all call `connect` with the injected `sqlResolveHost`/`sqlIsBlocked`, which `SourceService.scala:48` and `InProcessPipelineEngine.scala:114` thread through.
  - **The exception is query cancellation.** Both drivers open a *new* socket through the socket factory, off the connect thread:
    - pgjdbc: `QueryExecutorBase.sendQueryCancel` (lines 191-206) runs `new PGStream(pgStream.getSocketFactory(), pgStream.getHostSpec(), ...)`. It is triggered by `PgStatement` line 1044-1047, a `StatementCancelTimerTask` on the connection's shared timer thread.
    - Connector/J: `CancelQueryTaskImpl.run` (lines 66-96) starts a new `Thread` and calls `new NativeSession(hostInfo, ...)` followed by `newSession.connect(...)`, which creates a fresh factory and runs a fresh `getAllByName`.
    - Helio arms both of these: `SqlRowReader.scala:65` and `SqlConnectionProbe.scala:51` call `stmt.setQueryTimeout`. `SqlPooledAccess.scala:19` already reasons about SQLSTATE `57014`, which is a cancel landing.
    - Today the cancel connection has no thread-local set, so it falls back to the production denylist on the driver's own DNS answer. Under D3/D4 ("no pin -> refuse") every timeout cancel would be refused. The design does not mention this path.
- **D2:** `checkResolvedHost` (ContentSourceEgressOps.scala:101-112) returns `Disallowed` if *any* resolved address is blocked, so every address in an `Allowed` resolution has passed `isBlocked`. The claim holds. `EgressCheck.Allowed(address)` currently carries only `head`, so D2 needs a new surface, and the design leaves that choice to the executor while requiring that `Allowed(_)` matches do not change. That is acceptable.
- **The socket's current behaviour (SqlEgressSocketFactories.scala:23-56):** it validates `isa.getAddress`, and an absent thread-local falls back to the production denylist. `Socket.connect(endpoint)` delegates to the overridden two-argument form, so overriding that form is enough.
- **Test inventory:** `SqlConnectorTlsSpec.scala:77` and `:119` call `DriverManager.getConnection` directly inside `EgressConnectGuard.withPredicate(...)`, with no pin. Task 3.1 does not name this spec.
- **Pooled path:** `SqlPooledAccess.withConnection` resolves the host once in its borrow re-check (line 40). The opener's `connect` then resolves it again (line 46), so a pool miss makes two resolver calls. The pin comes from the second call, the one inside `connect`, so this is not a hole. D6(c)'s "exactly once per connect" count has to be scoped to `connect`, not to a pooled read.
- **D5 residual (pgjdbc's eager lookup whose result is discarded):** I judge it acceptable as documented and see no need to escalate it. In production the gate's own `resolveHost` already performs the same system lookup, so the extra query discloses nothing new. Under D3 its result never selects the destination. It is conditional on `shouldResolve()`, which is worth one sentence in the doc comment. The cancel path is a different matter: it is not a discarded lookup, it is a second, unpinned destination decision. That gap is what blocks this design.

### Verdict: REFUTE

### Change Requests

1. **Plan for the query-cancel side connections. They are SQL connect paths that do not go through `connect` or the thread-local.**
   - pgjdbc reuses the connection's factory *instance* and `HostSpec` on its timer thread (QueryExecutorBase.java:206).
   - Connector/J builds a new `NativeSession` and a new factory on its own thread (CancelQueryTaskImpl.java:95-96).
   - As written, D3/D4 would refuse every cancel that `setQueryTimeout` arms (SqlRowReader.scala:65, SqlConnectionProbe.scala:51). After that, a timed-out query keeps running on the customer's database until the socket abort, a behaviour change the proposal never states.
   - The design must pick and justify one option. Possible directions:
     - capture the pin in the PG factory's constructor, which runs on the connect thread because of the per-connection instantiation at ConnectionFactoryImpl.java:336, so the cancel stream reuses the validated address;
     - for MySQL, choose explicitly between `queryTimeoutKillsConnection=true`, a pin carried some other way, or a documented refusal.
   - It must add a spec case per dialect that fires a real query timeout and shows where the cancel connects (or that it is refused).
   - If the choice is to refuse cancels, that weakens cancellation of queries on customers' databases, and it must be escalated rather than self-approved.
   - Update the Planner Notes' claim that "every SQL connect funnels through `SqlConnectorDriver.connect`" accordingly.

2. **D3's check cannot apply unchanged to MySQL sockets, and D4 says it does ("D3 applies to it too").**
   - D3 matches `isa.getHostString` against the configured host and substitutes `validated.head`.
   - In the D4 loop, the socket receives `new InetSocketAddress(pinnedAddr, port)`. Its `getHostString` is the `InetAddress`'s embedded hostname if it has one, and otherwise its literal. A fake resolver returning `InetAddress.getByName("127.0.0.2")` therefore produces a mismatch and the connection is refused.
   - Head substitution would also collapse D4's multi-address loop to a single address.
   - Specify separately what the MySQL path validates. For example: the address must be a member of the pinned validated set (compared by address bytes), and it must be re-checked against the predicate. Say whether PG and MySQL share one socket class with two modes or use two classes.

3. **Define D3's host-string equality for IP-literal hosts.**
   - `config.host` may legally be an IPv4 literal or a bracketed IPv6 literal (the charset at ContentSourceEgressOps.scala:120 admits `[]:`).
   - State how `isa.getHostString` (as pgjdbc builds it from `HostSpec.getHost()`) is compared with the pinned configured host for these forms, so that a currently working literal-host source does not start being refused.
   - Add a spec case for an IPv4 literal on both dialects and a bracketed IPv6 literal on PostgreSQL, or explicitly document the refusal.

4. **Complete the inventory of affected specs.**
   - `SqlConnectorTlsSpec.scala:77` (a successful connect under `withPredicate(_ => false)` with no pin) will break when an absent pin fails closed.
   - Task 3.1 must name `SqlConnectorTlsSpec` next to `SqlConnectorRebindingSpec` and `SqlEgressSocketFactoriesSpec`, and say how the TLS path is pinned in that spec without weakening its assertions. That spec is the evidence that HEL-1864's verify-full and SNI behaviour survives the change.

5. **Reconcile D5 with the Risks section and with D6(a) on PostgreSQL DNS use.**
   - D5 plans a PostgreSQL test in which "a `.invalid` name still connects via the pin". Such a test performs a real network DNS query, through the eager lookup.
   - The Risks section says that "tests avoid it on the PostgreSQL path".
   - The lane's known-flake list already includes a DNS timeout on `example.invalid`.
   - Either drop that PostgreSQL `.invalid` case and use the `localhost` to `127.0.0.2` proof only, or state why its outcome cannot depend on DNS latency and bound its timeout. As planned, no PostgreSQL spec should depend on a network DNS answer or on its timing.

### Non-blocking notes

- D6(a) for PostgreSQL: the listener must bind to exactly `127.0.0.2`, not to a wildcard address. A wildcard bind would accept a connection to 127.0.0.1 as well, and the proof would pass vacuously. A same-port listener on 127.0.0.1 that asserts zero accepts makes the proof stronger.
- D6(c): scope the resolver-call count to `SqlConnectorDriver.connect`. A pooled miss legitimately makes two calls (the borrow re-check, then `connect`).
- D5 doc comment: mention that the eager lookup depends on `HostSpec.shouldResolve()`, which is controlled by the `socksProxyHost` system property.
- The executor's spec mutations should include "the PG factory ignores the captured pin on the cancel stream", once change request 1 is resolved.
