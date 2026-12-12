## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD a2eb694eabe5aae34a005e36ad8c80ccac61ef34. The planning artifacts are uncommitted files in the change dir. I extracted extra driver sources into `.concertino/scratch/HEL-2088/skeptic-src2/` and put one JDK probe in `.concertino/scratch/HEL-2088/skeptic-probe/`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/sql-host-resolver-seam/HEL-2088`.

#### D8 preconditions, PostgreSQL (pgjdbc 42.7.13): hold

- **One factory per connection, on the connecting thread.** `ConnectionFactoryImpl.java:336` calls `SocketFactoryFactory.getSocketFactory(info)`, which calls `ObjectFactory.instantiate` (`SocketFactoryFactory.java:38-39`). That builds a new instance on every call, trying a `(Properties)` constructor first, then `(String)`, then no-arg (`ObjectFactory.java:49-70`).
- **The connect stays synchronous.** `Driver.connect` goes straight to `makeConnection` when `timeout <= 0` (`Driver.java:304-305`). The timeout comes from the `loginTimeout` property, and `DriverManager.getLoginTimeout()` is consulted only when that property is absent (`Driver.java:730-739`). Helio sets `loginTimeout=0` explicitly for PostgreSQL (`SqlConnectorDriver.scala:100`). So a JVM-wide login timeout, such as one HikariCP might set, cannot move the connect onto a driver thread.
- **Every stream of a connection reuses the same factory instance.** That covers the startup retries (`ConnectionFactoryImpl.java:147,172,221,367`), the SSL fallback stream copies (`:603,635,696` and `PGStream.java:164`) and the cancel stream (`QueryExecutorBase.java:206`: `new PGStream(pgStream.getSocketFactory(), pgStream.getHostSpec(), ...)`).
- **Conclusion:** a target captured in the constructor reaches the cancel stream on the timer thread. D8's PostgreSQL half is sound.

#### D8 preconditions, MySQL (Connector/J 8.3.0): hold

- **The cancel session gets the same `PropertySet` instance.**
  - `ConnectionImpl.java:386,391` creates `this.propertySet` and passes it to `new NativeSession(hostInfo, this.propertySet)`.
  - `CoreSession.java:85,107-108` stores it and returns it unchanged.
  - `CancelQueryTaskImpl.java:95` builds `new NativeSession(hostInfo, session.getPropertySet())` on a fresh `Thread` (`:68,132`).
  - `NativeSession.connect` (`NativeSession.java:119-120`) hands `this.propertySet` to `NativeSocketConnection.connect`.
  - `NativeSocketConnection.java:61-62` creates a new factory and calls `socketFactory.connect(host, port, propSet, loginTimeout)`.
  - So the original factory's `connect` and the cancel factory's `connect` receive the identical `PropertySet` instance.
- **Identity keying works with a plain map.** `DefaultPropertySet` overrides neither `equals` nor `hashCode`; a grep finds only a `String.equals` at `:77`. A `java.util.WeakHashMap` therefore already behaves as identity-keyed.
- **The thread-local cannot leak into the cancel thread.** `EgressConnectGuard` uses a plain, non-inheritable `ThreadLocal` (`SqlEgressSocketFactories.scala:24`), so the cancel thread sees no target and falls through to the map lookup, as D8 intends.
- **Leaks are avoidable.** The map value (addresses plus the predicate closure over `config` and `isBlocked`) holds no reference back to the `PropertySet`, so the entry is collectable once the connection is.

#### Round-1 change requests: is each one resolved?

1. **Cancel side connections.** Resolved by D8, which pins rather than refuses, keeps a fail-closed escalation clause and adds spec (f) plus a cancel mutation. The Planner Notes no longer claim that everything funnels through `connect`.
2. **MySQL under D3.** **Not resolved.** See Change Request 1 below.
3. **IP-literal hosts.** Resolved: D3 strips brackets and compares case-insensitively, and spec (e) covers IPv4 on both dialects and bracketed IPv6 on PostgreSQL.
4. **`SqlConnectorTlsSpec` inventory.** Resolved: D6 names `:77` and `:119`, says they are pinned through a test helper on the same guard while keeping every TLS assertion, and task 3.1 names the spec.
5. **PostgreSQL `.invalid` DNS dependence.** Resolved: D5 forbids any PostgreSQL spec that depends on a network DNS answer and uses `localhost` → `127.0.0.2`.

#### Other checks

- **D2.** Already verified in round 1; the per-connect scoping of the resolver count is now stated.
- **Spec delta.** It states pinning, re-validation and no URL rewriting, and its rebinding and "the policy's resolver decides" scenarios match the ticket's acceptance criteria. It has no scenario for cancel side connections; see the notes.
- **AC trace.**

  | AC | Covered by |
  | --- | --- |
  | AC1 | D1-D4, D8 |
  | AC2 | D3 predicate, D6(b)(c) |
  | AC3 | D6 plus the mutation list |
  | AC4 | D6(a) |
  | AC5 | D5 |

  AC1 is covered only once Change Request 1 below is fixed for MySQL multi-record hosts.

### Verdict: REFUTE

### Change Requests

1. **D3's target rule collapses D4's MySQL address loop to `validated.head` in production. Round-1 CR2 is therefore still open.**

   **The problem.** D3 picks `validated.head` whenever `isa.getHostString` equals the configured host, and it assumes that the MySQL loop's `InetSocketAddress(pinnedAddr, port)` carries a literal instead. It does not. Production resolution is `InetAddress.getAllByName(host)` (`ContentSourceSupport.scala:86-87`), and the addresses it returns carry the hostname. `InetSocketAddress.getHostString` returns that name. JDK probe (`.concertino/scratch/HEL-2088/skeptic-probe/HostStringProbe.java`), output:

   ```
   getAllByName(localhost) -> localhost/127.0.0.1 hostString=localhost
   getAllByName(localhost) -> localhost/0:0:0:0:0:0:0:1 hostString=localhost
   getByName(literal) hostString=127.0.0.2
   getByAddress(name) hostString=db.invalid
   ```

   **What breaks.** For a real MySQL host, every iteration of D4's loop matches D3's first branch and connects to `validated.head`. The fall-through to the next A/AAAA record that D4 promises (and that the Risks section's "loop in the resolver's own order, as `getAllByName` did" mitigation relies on) silently becomes N retries of the first address. This is not a security hole, because head is validated. It is a behaviour regression against the design's own D4: a multi-record MySQL host whose first address is down stops failing over.

   **Why the planned tests miss it.** Fake resolvers built from `InetAddress.getByName("127.0.0.x")` produce literal host strings, so D6 as written passes either way.

   **Required revision.**
   - Choose the target by dialect or factory, not by comparing host strings. For example:
     - the PostgreSQL factory's socket always pins to `validated.head` and ignores `isa.getAddress`, which is the driver's own lookup;
     - the MySQL factory hands each socket the address it is looping over, which must be a byte-equal member of the pinned set and pass the predicate.
   - State that the socket connects to `new InetSocketAddress(target, isa.getPort)`, never to the endpoint as passed. On PostgreSQL that endpoint can be the driver's own lookup, or unresolved when `shouldResolve()` is false.
   - Add a D6 case: a fake resolver returning **hostname-bearing** addresses (`InetAddress.getByAddress("<configured host>", bytes)`) for two loopback addresses. The first has no listener, so the connect is refused with a `ConnectException`, a `SocketException`. The MySQL connect must reach the second.
   - Add a matching mutation: "the MySQL socket substitutes head" must turn that case red.

### Non-blocking notes

- **Spec delta.** Consider a scenario for cancel side connections, such as "a query-timeout cancel connects only to the validated address of the original connection", so the D8 behaviour is part of the contract and not only of the design.
- **Concurrency of the D8 weak map.** Original connects run on many threads at once, so the map must be synchronized (for example `Collections.synchronizedMap(new WeakHashMap)`). Say so in task 2.4.
- **MySQL cancel spec (f).** There is no real MySQL server in the test environment. `SqlReadOnlyTxnSpec.scala:33` has a `FakeMysql` and `FakeMysqlTlsServer.scala` writes the handshake. The executor will need a fake that completes a handshake, stalls a query and accepts the `KILL QUERY` connection. If that proves infeasible, a unit-level proof is a valid substitute: call `MysqlEgressSocketFactory.connect` on a fresh thread with the original session's `PropertySet`. It must be labelled as such, not silently swapped in.
- **Reuse by HEL-2090 on PostgreSQL.** A fake host that is not in `/etc/hosts` still triggers pgjdbc's discarded eager lookup (D5), so it costs real DNS latency even though it does not decide the destination (an unresolvable name yields an unresolved `InetSocketAddress` whose host string still matches the configured host). It is worth one sentence in the D5 doc comment so HEL-2090 uses hosts-file names on PostgreSQL.
- **Cosmetic.** D8 sits between D5 and D6, and `tasks.md` has an empty "Standing Constraints" heading.
