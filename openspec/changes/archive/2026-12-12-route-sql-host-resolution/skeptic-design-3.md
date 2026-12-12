## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD a2eb694eabe5aae34a005e36ad8c80ccac61ef34. The planning artifacts are uncommitted files in the change dir. Driver sources were read from `.concertino/scratch/HEL-2088/{src,skeptic-src,skeptic-src2}`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/sql-host-resolver-seam/HEL-2088`.

#### Earlier change requests: is each one resolved?

| Item | Status | Evidence |
| --- | --- | --- |
| R2 CR1 (D3 collapsed the MySQL loop to `validated.head`) | **Resolved** | D3 now picks the target by factory: PostgreSQL uses `head`, MySQL uses the address its loop hands it, and both check byte-equal membership plus the predicate. Case (g) uses hostname-bearing addresses, and the mutation "the MySQL socket substitutes `validated.head`" is listed. |
| R1 CR1 (cancel side connections) | Resolved | Done in round 2. D8 now specifies a synchronized weak map, and the spec delta has a cancel scenario. |
| R1 CR2, CR3, CR5 | Resolved | Done in round 2. CR3: D3 says no host-string comparison is left, so IP-literal hosts need no special case. |
| R1 CR4 (inventory of affected specs) | **Not fully resolved** | See CR1 below. The inventory names only the `withPredicate` sites of `SqlConnectorTlsSpec`. Several more specs break under pinning. |
| R2 notes | Addressed | Cancel scenario added. Synchronized map is in task 2.4. The MySQL cancel substitute must be labelled. The D5 doc comment carries the hosts-file guidance for HEL-2090. Cosmetic leftovers: D8 still sits between D5 and D6, and `tasks.md` still has an empty "Standing Constraints" heading. |

#### New ground-truth checks

- **Connector/J 8.3.0 `StandardSocketFactory` (skeptic-src, lines 47-233):** D4's override is feasible.
  - `connect` is a public generic method (`:116`) and is not final.
  - `host`, `port`, `rawSocket`, `sslSocket` and the login-timeout fields are `protected` (`:50-68`), and so are `createSocket(PropertySet)`, `configureSocket`, `resetLoginTimeCountdown` and `getRealTimeout` (`:77,94,209,227`).
  - The only other lookup in the method is `localSocketAddress` (`:124-126`). Helio never sets that property, and the database-name pattern stops it being injected through the URL.
- **Host charset (`ContentSourceSupport.scala:120`, `^[A-Za-z0-9.\-:\[\]]+$`):** it excludes `,`. A multi-host JDBC URL is therefore impossible, and PostgreSQL's single-address `head` keeps today's semantics, since `getByName` is `getAllByName(...)[0]`.
- **Pool opener (`SqlPoolRegistry.scala:26-27`):** it is a custom pool, not HikariCP, and it calls `SqlConnectorDriver.connect` on the borrowing thread. No background filler thread opens connections without the thread-local.
- **`SqlConnectorDriver.scala`:** 373 lines (D7 is accurate). `connect` takes `connectIsBlocked` (`:151,160`), which is the "predicate" D3 applies. MySQL sets no `connectTimeout` (grep finds none in `domain/connectors`), so Connector/J's default of 0 applies, which leaves only the OS SYN timeout.
- **pgjdbc `PGStream.createSocket` (src, lines 255-271):** the eager `new InetSocketAddress(host, port)` sits inside `if (!socket.isConnected())` (`:263`). `ObjectFactory.instantiate` (skeptic-src2 `:56-74`) prefers a `(Properties)` constructor. See CR2.
- **Spec inventory under pinning:** I grepped the test tree for SQL specs whose resolver returns a non-local address while the server they expect is local. See CR1.

#### AC trace

| AC | Covered by |
| --- | --- |
| AC1 | D1-D4, D8 |
| AC2 | D3 predicate, D6 (b) and (c) |
| AC3 | D6 plus mutations. **Not met for (b)**, see CR3. |
| AC4 | D6 (a). On PostgreSQL only with hosts-file names, see CR2. |
| AC5 | D5. **Its premise is refuted**, see CR2. |

### Verdict: REFUTE

### Change Requests

1. **Pinning moves at least four existing SQL spec files onto real outbound TCP connections to 93.184.216.34. D6 and task 3.1 neither name these files nor say how they change.**

   Each of these specs feeds `SqlConnectorDriver.connect` a resolver that answers `93.184.216.34` with a permissive `isBlocked`. Today they work only because the driver resolves `localhost` on its own and reaches a local fake or embedded server. Under D3, the connection goes to the pinned address, which is the public internet.

   | Spec | Location | What happens under pinning |
   | --- | --- | --- |
   | `SqlTlsPostgresSpec.scala` | `:19` `resolvePublic`, used by every `connect` (`:30`) | 8 HEL-1864 cases dial out |
   | `SqlTlsMysqlSpec.scala` | `:16,27` | 7 cases dial out. With no MySQL `connectTimeout`, each waits for the OS SYN timeout (about 2 min), enough to blow the 600 s shard limit. |
   | `SqlConnectorTlsSpec.scala` | `:84-86`, `:95-97`, `:104-106` | Dials out. D6 names only `:77` and `:119` of this file. |
   | `SqlConnectorRebindingSpec.scala` | `:30-31` `publicOnFirstLookup` | All four `connect` cases change meaning. The `:91-103` "connect and run a query" case and the two hook-only cases (`:59-89`) would dial 93.184.216.34. Their "`SqlEgressRefusedException`" assertions cannot survive as written, which contradicts D6's "without weakening any assertion". |

   **Required revision.** In D6 and task 3.1:
   - List these files, and also any others a grep for `getByName("<public literal>")` and for SQL `resolveHost` overrides finds.
   - State the replacement rule: a resolver maps the configured host to the local listener's address, the permissive `isBlocked` is unchanged, and every TLS, SNI and verify-full assertion stays byte-identical.
   - Say how each rebinding case is re-expressed, for example with a predicate that treats `127.0.0.2` as "public" and `127.0.0.1` as internal.
   - Name which old assertions legitimately change from "refused" to "connected only to the pinned address, zero accepts on the internal listener".
   - Add the rule "no spec may open a TCP connection to a non-loopback address".

2. **D5's premise that pgjdbc's eager lookup cannot be avoided is refuted by the driver source. The design also self-approves the residual instead of escalating it.**

   `PGStream.createSocket` builds `new InetSocketAddress(host, port)` only when `!socket.isConnected()` (`PGStream.java:263`). Suppose `PgEgressSocketFactory.createSocket()` returns a socket it has already connected to the pinned target, using the target's port and a connect timeout read in a `(Properties)` constructor (`ObjectFactory.java:56-61` tries that constructor first). Then pgjdbc skips its lookup entirely. That would also apply to the cancel stream, which reuses the same factory instance. PostgreSQL would then be DNS-free like MySQL, and HEL-2090 could use any fake name on both dialects (see AC4 and the ticket goal "host-rule tests run without real DNS"). The Planner Notes cite "skeptic-design-1 judged D5 acceptable" as authority. Round 1 judged it acceptable *as unavoidable*, and that is now shown false.

   **Required revision.** Do one of the following:
   - (a) Adopt the pre-connected socket. Update D3, D5 and D6: PostgreSQL proofs may then use `.invalid` names. Add a mutation, "the factory returns an unconnected socket", that turns a DNS-free PostgreSQL `.invalid` case red.
   - (b) Record the concrete, evidenced reason it cannot work, for example an interaction with `connectTimeout`, `localSocketAddress`, `MakeSSL`, GSS or a startup retry, and escalate the residual to the owner instead of self-approving it, as the driver brief requires.

3. **D6(b) does not prove that each host rule is refused *by the fake resolver*. The seam-bypass mutation leaves it green.**

   - The gate's refusal message is `Host '<h>' resolves to a disallowed address` (`ContentSourceEgressOps.scala`, `checkResolvedHost`), and it names no address.
   - Suppose (b) asserts only "`SqlEgressRefusedException`, zero accepts".
     - Under the mutation "`connect` resolves via `defaultResolveHost`", a `.invalid` host is refused as `Could not resolve host`.
     - A `localhost` host, which D5 prescribes for PostgreSQL proofs, is refused as loopback.
     - Either way (b) stays green. Only (a) catches the mutation, so no per-class case shows "no real DNS lookup deciding the outcome" (AC3, driver brief).

   **Required revision.** For every (b) case on both dialects:
   - Use a host the system resolver cannot map to a refusal of the same kind.
   - Assert the `disallowed address` refusal, not `Could not resolve`.
   - Assert that the fake resolver was invoked for the configured host.
   - State that the `defaultResolveHost` mutation must turn (b) red, not only (a).

### Non-blocking notes

- The configured host in `ConnectTarget(configuredHost, ...)` no longer drives any decision under D3. Either drop it or say it is diagnostic only, so the executor does not reintroduce a host-string check.
- `RefinementEgressFixture.scala:50-53` has a comment saying the SQL drivers resolve the host themselves. It becomes false after this change, so update it in this PR (HEL-2090 will read it).
- Cosmetic: move D8 after D7, and fill or delete the empty "Standing Constraints" heading in `tasks.md`.
