## Context

- `backend/src/test/scala/com/helio/testsupport/FakeMysqlServer.scala` (192 lines, HEL-2101): multi-session fake, bind address
  parameter, greeting without `CLIENT_SSL` (server version `8.0.33-fake`, connection id 1, 2, ... per accept), OK to the
  HandshakeResponse, then a command loop (stall/KILL/variables). `SO_TIMEOUT` 30 s. Thread names `fake-mysql-accept`,
  `fake-mysql-session-<n>`. `close()` closes every socket and joins every thread (2 s bound each).
- `backend/src/test/scala/com/helio/domain/connectors/FakeMysqlTlsServer.scala` (93 lines, HEL-1864 D6): binds `127.0.0.1`,
  serial accept on one thread `fake-mysql-tls`, greeting (`8.0.0-fake`, id always 1) with `CLIENT_SSL` only when `offerSsl`;
  `SO_TIMEOUT` 10 s; reads the first client packet; a 32-byte packet with TLS offered and a context is an SSLRequest -> either
  writes 32 garbage bytes (`breakTls`) or upgrades the socket server-side and reads the HandshakeResponse over TLS; a >32-byte
  first packet is a plaintext HandshakeResponse. Then it closes the connection (no OK). Flags: `sslRequested`, `tlsCompleted`,
  `plaintextResponse`, `tlsResponse`. `close()` only closes the server socket. Only user: `SqlTlsMysqlSpec` (7 cases), whose
  "positive control" and "insecure" cases rely on the connect FAILING after the handshake (`intercept[Exception]`).
- `SqlHostSeamCancelSpec`: `beforeAll` starts `VerifiedEmbeddedPostgres`; only the first of four cases uses it.
- `SqlHostSeamMysqlCancelSpec`: `outcome.sessions.map(_.local) shouldBe List(validated, validated)` and the `k.local` element
  of `kills ... shouldBe List((2, validated, 1))`. The fake's `ServerSocket` binds only `127.0.0.2`, so every accepted socket's
  local address is `127.0.0.2` by construction: no behaviour of the code under test can make either differ. These are the two
  always-true assertions of the ticket. The facts that do prove the cancel went to the pinned address are the session
  count/ids, the KILL's connection/target ids, the `127.0.0.1` same-port decoy seeing only its sentinel, and the resolver being
  asked once. Its leaked-thread check (`liveFakeThreads`) scans every live JVM thread matching
  `fake-mysql-(accept|session-\d+)`: global, not scoped to its own fake.
- Same shape, also in scope: `SqlHostSeamCancelSpec` "connect only to the pinned address" asserts
  `cancel.get.getInetAddress shouldBe 127.0.0.2` after `isSuccess` against a listener bound only to `127.0.0.2`.
- Same shape, OUT of scope (reported, not changed): `SqlEgressSocketFactoriesSpec.scala:90`.

## Goals / Non-Goals

**Goals:** one MySQL fake; Postgres started only for the Postgres case; no unlabelled always-true assertion in these specs;
every spec green; runtime of the affected specs not larger than before.

**Non-Goals:** any production change; new TLS or cancel coverage; changing `SqlConnectorDriver.scala`; touching
`PinnedPoolReuseSpec`/`SqlHostSeamSpec` (their `127.0.0.2` uses are listener binds, not assertions) or
`SqlEgressSocketFactoriesSpec`.

## Decisions

**D1 — TLS as a constructor mode of `FakeMysqlServer`, handshake-only.** Add a sealed mode, e.g. `FakeMysqlServer.Tls`: `Off`
(today's behaviour, the default, so `SqlHostSeamMysqlCancelSpec` keeps its behaviour) and
`HandshakeProbe(context: Option[SSLContext], offerSsl: Boolean, breakTls: Boolean)`. In probe mode the greeting carries
`CLIENT_SSL` iff `offerSsl`, the first packet is classified exactly as today (32 bytes + offered + context -> SSLRequest ->
break or upgrade and read the response over TLS; >32 bytes -> plaintext response), the four `AtomicBoolean` flags are set the
same way, and the connection is then closed WITHOUT an OK — preserving the "connect fails after the handshake" behaviour the
TLS spec's positive controls depend on. Probe sessions use `SO_TIMEOUT` 10 s, as before. One greeting builder takes the SSL
bit and the connection id; one `readPacket`/`write`. Stated choices for the differences: the server version is the shared
`8.0.33-fake` in both modes (Connector/J may branch on it, so this is deliberate and is confirmed by the green 1.1 run after the
fold); the connection id in probe mode is the per-accept counter (no longer fixed at 1; no TLS case reads it). Alternative
rejected: a full TLS command loop (answer OK over TLS) — it would turn the positive controls from "fails after the handshake"
into "succeeds", changing what `SqlTlsMysqlSpec` proves.

**D2 — `SqlTlsMysqlSpec` binds `127.0.0.1`** explicitly (the resolver maps `localhost` there and the minted cert's SAN covers
it); its assertions are unchanged, only the construction expression. The merged fake stays ≤ ~300 lines.

**D3 — Fake threads: instance-tagged names, and the leak check scoped to its own fake.** Each `FakeMysqlServer` takes a
unique tag from a companion `AtomicInteger` and exposes it as `threadTag` (e.g. `"fake-mysql-7"`); its threads are named
`<threadTag>-accept` and `<threadTag>-session-<n>` in both modes. `SqlHostSeamMysqlCancelSpec` captures its fake's `threadTag`
in the scenario and its leak check matches only `<that tag>-(accept|session-\d+)`, so another spec's fake (now the TLS spec's,
too) can never make it red. `close()` joins every thread in both modes. Because the regex is a real assertion being edited, it
is re-shown red under the mutation HEL-2101 already proved red (`evidence-2.6-red-close-leaks-listener.txt`): remove
`server.close()` from `close()`, joins kept -> the "leave no fake accept or session thread alive" case goes red listing
`<tag>-accept`, and its `rebind` fails too. This also proves the scoped regex really matches the fake's own tagged threads (a
regex that never matched would pass vacuously). Skipping only the joins is NOT used: `server.close()` still ends the acceptor
and the client already closed its sessions, so that red would be timing luck. Accepted consequence: a fake that `pair()`
closes on a decoy-bind retry has its own tag and is not covered by the leak check (reported in the final report).

**D4 — Postgres scoped to its case.** Drop `BeforeAndAfterAll` from `SqlHostSeamCancelSpec`; the Postgres case starts
`VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder())` itself and closes it in `finally`. The MySQL cases start nothing.

**D5 — The always-true assertions are labelled guards, not removed.** Keep them, with a comment that says what is true: they
are GUARDS that only document the bind invariant (the fake binds only `127.0.0.2`, so an accepted socket's local address is
`127.0.0.2` by construction); they are redundant with the decoy, id and resolver assertions, and no mutation of the code under
test can turn them red. The comment must NOT claim they would catch a wildcard bind (they would not: under a wildcard bind a
correct cancel still arrives on `127.0.0.2`, and the same-port `127.0.0.1` decoy could not bind at all). Split the KILL tuple
so the guard part (`k.local`) is a separate labelled line and `(byConnection, target)` stays a real assertion. The
`getInetAddress` check in `SqlHostSeamCancelSpec` gets the same guard label (given `isSuccess`, only a coincidental foreign
listener on that port could make it differ). Chosen over replacing with a "failable" local-address check because that needs a
wildcard bind, which collides with the same-port decoy on Linux.

**D6 — Evidence.** Baseline first: before any change, commit runs (`.txt`) of the four specs with per-suite runtimes
(`SqlTlsMysqlSpec`, `SqlHostSeamCancelSpec`, `SqlHostSeamMysqlCancelSpec`, plus `SqlHostSeamSpec` as a neighbour) — at least
TWO runs, so the noise margin is visible. After: the same command, at least two runs, timings compared per suite (watch
`SqlTlsMysqlSpec`: the merged `close()` joins threads, a stuck probe session would show as about +2 s per case). Mutations,
each run as a committed `.txt` naming the case predicted red and the case observed red, then reverted:
- (a) probe mode drops `CLIENT_SSL` even when `offerSsl` -> predicted red: the verify positive control "complete TLS and
  send the HandshakeResponse over it" and the INSECURE case "complete the TLS handshake with a self-signed server".
- (b1) probe mode never sets `tlsResponse` -> predicted red: positive control's `fake.tlsResponse.get shouldBe true`.
- (b2) probe mode falls through to the Off-mode OK and command loop after a plaintext HandshakeResponse -> predicted red:
  "insecure: send a plaintext HandshakeResponse to a server without TLS" (`intercept` finds no exception).
- (c) the fake RECORDS a wrong target for a KILL (`Kill(id, sock.getLocalAddress, target + 1)` only; the parsed `target`
  and the latch countdown stay correct, so connection 1 is still released) -> predicted red: the split `(byConnection, target)`
  KILL assertion (and only it among the cancel spec's KILL lines; the guard line stays green).
- (d) the Postgres case with `setQueryTimeout(0)` -> predicted red: `.failed.get` throws / `< 6.0` fails, proving the case
  still runs a real Postgres timeout after D4.
- (e) remove `server.close()` from `close()`, joins kept -> predicted red: the leaked-thread case under the new scoped regex
  listing `<tag>-accept` (D3). The `rebind` line runs after it in the same test, so it is not observed; record observed reds
  per case and first failing line (the same applies to (a)).
Runtime check for D4: run only the three MySQL cases of `SqlHostSeamCancelSpec` (`-z`) before vs after and show no Postgres
start after (log line or timing).

## Risks / Trade-offs

- Folding changes `SqlTlsMysqlSpec`'s fake from serial accept to per-connection threads; Connector/J opens one connection per
  connect, so behaviour is the same, but the evaluator should confirm no case relied on serialisation.
- sbt runs suites sequentially within a fork (`Test / testForkedParallel := false`); D3's scoping removes the cross-spec
  coupling anyway rather than relying on that.
