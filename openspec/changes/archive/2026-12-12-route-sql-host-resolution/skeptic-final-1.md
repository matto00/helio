## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD d6bfdb8e91be2ce436564b2674b88eb702fb25b5. Base a2eb694eabe5aae34a005e36ad8c80ccac61ef34, resolved live with
`resolve-review-base.sh`. This is a backend-only diff: no `frontend/**` changes, so there was no UI review.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/sql-host-resolver-seam/HEL-2088`.
- **Diff read in full** (main code): `SqlConnectorDriver.scala`, `SqlEgressSocketFactories.scala`, `EgressCheck.scala` and
  `ContentSourceEgressOps.scala`.
  - `connect` resolves once, through the injected `resolveHost`, using `resolveConfigEgress` (`SqlConnectorDriver.scala:138-146`).
  - It then runs `DriverManager.getConnection` inside `EgressConnectGuard.withTarget(ConnectTarget(validated, port, predicate, host))` (`:176-177`).
  - `EgressCheck.Allowed` gains a second parameter list, `validated`. The first-list `Allowed(addr)` matches, equality and REST pinning are unchanged.
- **AC1, every connect path goes through `connect`:** I grepped `src/main` for `DriverManager` and `socketFactory`.
  - The only SQL `DriverManager.getConnection` is `SqlConnectorDriver.scala:177`. `PipelineRunNotifyBus` is the app's own DB and is out of scope.
  - These paths all reach `connect`: `executeRaw` (`:217`), `testConnection` (`:345`), the pool opener (`SqlPoolRegistry.scala:27`), the pooled reads, the engine `fetchPooled`, and infer/preview/refresh through `execute`/`executePooled`.
  - **PostgreSQL:** the factory has only a `(Properties)` constructor, which captures the target on the connecting thread. `createSocket()` returns a socket already connected to `validated.head`, re-validated by the predicate, so pgjdbc's `!isConnected` lookup branch never runs. The host-name overloads refuse.
  - **MySQL:** `connect` loops over `target.validated` in the resolver's order, not over `getAllByName`.
  - **Cancel side connections:**
    - PostgreSQL reuses the captured instance.
    - MySQL looks the target up in an identity-keyed `WeakHashMap` keyed by the session's `PropertySet`.
  - A missing target refuses, so the path fails closed.
- **AC2, production rules not weakened:** `isBlockedAddress` and the `checkResolvedHost` classification are untouched.
  - The connect-time predicate still defaults to `isBlocked(config.host, _)`, and each pinned socket re-applies it.
  - Rebinding: the resolver is called exactly once per `connect`, so there is no second lookup and no time-of-check/time-of-use gap. Spec (c) and `SqlConnectorRebindingSpec` assert `calls.get shouldBe 1` and zero accepts on the internal listener.
- **AC3, fake resolver with no real DNS, both dialects:** `SqlHostSeamBlockedClassesSpec` covers 12 blocked classes x 2 dialects under the production predicate.
  - Each case uses a `.invalid` host and asserts the "disallowed address" message, not "Could not resolve".
  - Each case asserts that the resolver was asked for exactly that host and that a listener accepted zero connections.
- **Mutations, re-run by me** in a detached worktree at `/home/matt/Development/helio/.concertino/scratch/HEL-2088/skeptic-mut`. I removed the worktree afterwards, and `git worktree list | grep -c skeptic-mut` returns 0.
  - **M3, the driver-side seam bypass:** I replaced the MySQL loop iterator with `InetAddress.getAllByName(hostname).iterator`.
    - Result: 6 of 21 failed: mysql (a), mysql (c), (g) failover, rebinding "never reach the internal address for mysql", and both cancel-unit pin cases.
    - This matches the executor's M3 claim, plus one additional rebinding case that also caught it.
  - **M2, PostgreSQL seam bypass:** `createSocket()` returns an unconnected socket, so pgjdbc would look the host up itself.
    - Result: 4 of 21 failed: pg (a) at `SqlHostSeamSpec.scala:45`, pg (c) at `:61`, `SqlConnectorRebindingSpec.scala:50`, and the PG real query-timeout cancel spec.
    - The run is DNS-free because the `.invalid` name cannot resolve.
  - I did not re-run M1 (`connect` uses `defaultResolveHost`). Its effect follows directly from the `.invalid` hosts: the default resolver cannot answer them, so all 24 (b) cases would fail on the "Could not resolve" assertion.
- **AC4, the seam is usable from tests (for HEL-2090):** `SqlHostSeamSpec` (a) maps `db.seam-a.invalid` to `127.0.0.2`.
  - The listener bound there accepts the connection, and a same-port `127.0.0.1` decoy accepts nothing (sentinel barrier).
  - `AcceptRecordingListener.start(bind, port)` is a reusable helper, with `require(bind.isLoopbackAddress)`.
- **AC5, residual driver lookups:** I checked by reading the driver paths and found none that decides the destination.
  - pgjdbc's lookup sits only on the `!socket.isConnected` branch.
  - TLS layering (`MakeSSL`, Connector/J `performTlsHandshake`) uses the configured host string only for SNI and verification, not to connect.
  - `localSocketAddress` is not set. GSS encryption is not attempted under the default `gssEncMode`.
  - The design states no residual lookup is left, which matches what I found.
- **No spec dials a non-loopback address:** I grepped SQL specs for public literals.
  - The remaining uses of `93.184.216.34` are in `SqlConnectorConfigShapeSpec` and `SqlConnectorEgressGuardSpec`.
  - Every one of them is refused before connect: an unknown dialect, URL-syntax hosts, a mixed public/private resolve that is `Disallowed`, or `checkEgressHost` only.
  - D7's moved specs now map `localhost` to `127.0.0.1`. Their TLS/verify assertions are byte-identical; only the resolver argument changed.
- **Gates, run myself:**
  - `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.Sql* ..."` with the lane DB: Total 274, succeeded 274, failed 0, canceled 2. The 2 canceled tests are the `HELIO_SQL_HEAP_EVIDENCE_PATH`-gated measurements.
  - `testOnly com.helio.services.patchsets.Refinement*HostGate* com.helio.services.sources.*Egress* com.helio.domain.connectors.RestApiConnector*`: 145 of 145 passed. This covers the `EgressCheck.Allowed` change on the REST side and the corrected `RefinementEgressFixture` SQL host.
  - `npm run check:scala-quality`: "Scala code-quality check: clean", exit 0.
- **File size:** `SqlConnectorDriver.scala` is 389 lines and `SqlEgressSocketFactories.scala` is 192. The new specs are 60, 105 and 120 lines. No file is past ~400.

### Verdict: CONFIRM

### Non-blocking notes
- The MySQL cancel proof is unit-level, and the spec delta says so (accepted D5 fallback). The PR body must carry the same label and list the two re-expressed `SqlConnectorRebindingSpec` rebinding assertions (D7).
- PostgreSQL pins `validated.head` only, with no failover. This matches the earlier single `getByName` and is documented in the factory doc comment.
- The PostgreSQL cancel stream now uses `connectTimeout` instead of pgjdbc's `cancelSignalTimeout`. Both default to 10 s; the factory doc comment records the difference.
- `SqlConnectorConfigShapeSpec` still feeds a public-literal resolver to paths that are refused before connect. If the shape check ever regressed, those cases would dial out. This is pre-existing and not grown by this change; it is a candidate tidy, not a blocker.
