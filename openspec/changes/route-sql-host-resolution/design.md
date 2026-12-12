## Context

See proposal.md (Why). `SqlConnectorDriver.connect` runs `checkConfigEgress(config, resolveHost, isBlocked)` and then
`DriverManager.getConnection` with the configured hostname in the URL. The drivers then resolve the name themselves:

- pgjdbc 42.7.13 `PGStream.createSocket` (lines 255-271): `socketFactory.createSocket()`, then, **only if the socket is
  not already connected** (`:263`), `new InetSocketAddress(host, port)` (an eager system lookup when
  `HostSpec.shouldResolve()`) and `socket.connect(address, timeout)`. `ConnectionFactoryImpl:336` builds one factory per
  connection via `ObjectFactory.instantiate`, which prefers a `(Properties)` constructor (`ObjectFactory.java:56-61`),
  on the connecting thread (Helio sets `loginTimeout=0`, `Driver.java:304,730-739`). The startup retries, SSL fallback
  streams and the cancel stream (`QueryExecutorBase:206`) reuse that factory instance.
- Connector/J 8.3.0 `StandardSocketFactory.connect` (`:116-175`): `InetAddress.getAllByName(host)`, looping
  `createSocket(pset)` + `connect` over every record; every member it uses is `protected`.

`EgressValidatingSocket` validates the address it is handed, so a rebind to an internal address is already refused
(HEL-998); the gap is that the destination comes from a second, real lookup. REST pins to the validated address.

Connect paths (verified by skeptic-design-1..3): every connection *open* runs `connect` on the borrowing thread (direct
execute, `testConnection`, `SqlPoolRegistry.opener` (custom pool, no filler thread), engine `fetchPooled`,
infer/preview/refresh). Not covered by `connect`: each driver's query-cancel side connection, armed by
`stmt.setQueryTimeout` (`SqlRowReader.scala:65`, `SqlConnectionProbe.scala:51`): pgjdbc reuses the connection's factory
on its timer thread; Connector/J `CancelQueryTaskImpl` builds a new `NativeSession(hostInfo, session.getPropertySet())`
(the same `PropertySet` instance) and a new factory on a new thread. TLS uses the URL hostname, which stays unchanged.

## Goals / Non-Goals

**Goals:** one resolution per connect, through the injected seam; every TCP connect (cancel side connections included)
only to a validated address; keep connect-time re-validation; no driver DNS lookup on either dialect, so tests can use
any fake name (HEL-2090).

**Non-Goals:** changing blocked address classes; REST; SQL pool reuse keying; TLS modes; dialects.

## Decisions

**D1. Pin through a connect target captured on the connecting thread.** Extend `EgressConnectGuard` to carry
`ConnectTarget(validated: Vector[InetAddress], port, predicate)` (plus the configured host for diagnostics only; no
decision may read it), set by `connect` around the synchronous `DriverManager.getConnection`. Rejected: rewriting the
JDBC URL to an IP literal (breaks verify-full and SNI; the spec forbids URL rewriting); a JVM-wide
`InetAddressResolverProvider` (global, affects the app's own lookups, loaded once at first use).

**D2. The validated list comes from the gate's single resolution.** `connect` obtains every validated address from its
one `resolveHost` call (any blocked address yields `Disallowed`). REST and existing `EgressCheck.Allowed(_)` matches stay
unchanged. The resolver-call count is per `connect` (a pool miss calls twice: borrow re-check, then `connect`).

**D3. PostgreSQL: the factory returns a socket already connected to the pinned address.** `PgEgressSocketFactory` gets
a `(Properties)` constructor that captures the current `ConnectTarget` and the connect timeout (pgjdbc's
`connectTimeout` property, same default) on the connecting thread. `createSocket()` re-validates `validated.head` (what
`getByName` used before) with the predicate and connects to `new InetSocketAddress(head, target.port)` before returning,
so `PGStream` skips its own lookup entirely (`:263`); the cancel stream reuses the instance and connects the same way.
A factory with no captured target refuses (fail closed). If the executor finds a concrete reason this cannot work
(connect timeout, `localSocketAddress` bind, `MakeSSL`, GSS, a startup retry), it records the evidence and stops for an
owner escalation; it does not fall back to the eager lookup silently.

**D4. MySQL: override `StandardSocketFactory.connect`.** `MysqlEgressSocketFactory.connect(hostname, port, pset,
loginTimeout)` loops over the pinned validated addresses in the resolver's order instead of `getAllByName`, keeping the
base method's login-timeout countdown, `configureSocket`, `connectTimeout`, `SocketException` fall-through and
`sslSocket = rawSocket`. Its socket connects only to `new InetSocketAddress(addr, port)` where `addr` is the loop's
address, a byte-equal member of the pinned set admitted by the predicate (never chosen by comparing host strings:
`getAllByName` addresses carry the hostname). No target refuses.

**D5. Cancel side connections are pinned, never refused.** PostgreSQL: covered by D3 (captured in the constructor).
MySQL: the original factory's `connect` registers its target in `Collections.synchronizedMap(new WeakHashMap)` keyed by
the session's `PropertySet` (`DefaultPropertySet` does not override `equals`/`hashCode`, so keys are identity); a
factory with no thread-local target (the cancel session) looks it up there. A cancel with no target is refused (fail
closed); if the `PropertySet` is not the same instance or the map cannot be made leak-free, stop and escalate
(`queryTimeoutKillsConnection=true` changes cancel semantics and needs an owner ruling). Each dialect gets a spec firing
a real query timeout; for MySQL that needs a fake server that handshakes, stalls a query and accepts the `KILL QUERY`
connection (extending `FakeMysql`/`FakeMysqlTlsServer`), or, if infeasible, a unit-level proof (calling
`MysqlEgressSocketFactory.connect` on a fresh thread with the original `PropertySet`) labelled as such in spec and PR.

**D6. New tests (red first, committed as .txt; split by dialect if a file would pass ~400 lines).** Fake names are
`.invalid` on both dialects, and no spec may open a TCP connection to a non-loopback address.
(a) a `.invalid` host the fake resolver maps to `127.0.0.2` reaches a listener bound to exactly `127.0.0.2`, with a
same-port `127.0.0.1` listener asserting zero accepts; (b) for every blocked class (loopback v4/v6, 10/172.16/192.168,
link-local incl. 169.254.169.254, `fd00::/7`, any-local, multicast), a `.invalid` host mapped there under the production
`isBlocked` is refused with the `disallowed address` message (not `Could not resolve`), the fake resolver was invoked for
that host, and zero connections are accepted; (c) a rebinding resolver (allowed first, internal later) is called once
per `connect` and never reaches the internal listener; (d) the socket/factory refuses with no target and with an
address outside the pinned set; (e) IPv4-literal hosts on both dialects and a bracketed IPv6 literal on PostgreSQL still
connect; (f) D5's cancel cases per dialect; (g) MySQL failover: two hostname-bearing loopback addresses
(`InetAddress.getByAddress(<host>, bytes)`), the first with no listener, reach the second.
Mutations, each red then reverted: `connect` resolves via `defaultResolveHost` (must turn (a) **and** (b) red); the PG
factory returns an unconnected socket (turns (a) red, DNS-free); MySQL falls back to `getAllByName`; the MySQL socket
substitutes `validated.head` (turns (g) red); the pinned address skips the predicate; a missing target proceeds; the PG
factory ignores its captured target on the cancel stream.

**D7. Existing specs moved off non-loopback destinations (task 3.1).** These feed `connect` a resolver answering
`93.184.216.34` with a permissive `isBlocked` and today reach a local server only because the driver resolves
`localhost` itself; under pinning they would dial the internet: `SqlTlsPostgresSpec` (`:19`, `:30`),
`SqlTlsMysqlSpec` (`:16`, `:27`), `SqlConnectorTlsSpec` (`:77`, `:84-86`, `:95-97`, `:104-106`, `:119`),
`SqlConnectorRebindingSpec` (`:30-31`, `:59-103`), plus any others a grep for public-literal `getByName` and SQL
`resolveHost` overrides finds. Rule: the resolver maps the configured host to the local server's address, the permissive
`isBlocked` is unchanged, and every TLS/SNI/verify-full assertion stays byte-identical; `withPredicate` sites are pinned
through a test helper on the same guard. Rebinding cases are re-expressed with a predicate treating `127.0.0.2` as
"public" and `127.0.0.1` as internal; an old "refused" assertion may become "connected only to the pinned address,
zero accepts on the internal listener" only where pinning removes the second lookup, and the PR lists each such change.
`RefinementEgressFixture.scala:50-53`'s comment that SQL drivers resolve hosts themselves is corrected.

**D8. File size.** `SqlConnectorDriver.scala` is 373 lines; new logic goes in `SqlEgressSocketFactories.scala` or a new
file so no file passes ~400 lines.

## Risks / Trade-offs

- [Thread-local unset elsewhere] → a missing target refuses (fail closed); spec (d).
- [Weak map leak or cross-session reuse] → identity-keyed, weak, keyed by the session's own `PropertySet`; spec (f).
- [Pre-connected PG socket breaks a pgjdbc path] → D3's stop-and-escalate clause; the full TLS specs (D7) exercise it.
- [Pooled connections] → the opener already calls `connect`; reuse keying unchanged (non-goal).

## Planner Notes

Self-approved: both drivers can be routed through the seam for every destination, cancels included, with no driver DNS
lookup left (D3 removes pgjdbc's eager lookup; skeptic-design-3 CR2). Any part that turns out not to route is escalated
to the owner, never silently accepted.
