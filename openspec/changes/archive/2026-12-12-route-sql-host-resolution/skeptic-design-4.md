## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD a2eb694eabe5aae34a005e36ad8c80ccac61ef34. The planning artifacts are uncommitted files in the change dir. I read the driver sources in `.concertino/scratch/HEL-2088/{src,skeptic-src,skeptic-src2}`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/sql-host-resolver-seam/HEL-2088`.

#### Earlier change requests: is each one resolved?

| Item | Status | Evidence |
| --- | --- | --- |
| R3 CR1 (specs that would dial 93.184.216.34) | Resolved | D7 now lists `SqlTlsPostgresSpec`, `SqlTlsMysqlSpec`, `SqlConnectorTlsSpec` (`:77`, `:84-106`, `:119`) and `SqlConnectorRebindingSpec`. It states the replacement rule and how the rebinding cases are re-expressed (`127.0.0.2` treated as "public"). D6 adds "no spec may open a TCP connection to a non-loopback address". My own grep found nothing else that dials out (details below). |
| R3 CR2 (pgjdbc's eager lookup can be avoided) | Resolved | D3 takes option (a): a pre-connected socket from a `(Properties)` constructor, with a stop-and-escalate clause. The Planner Notes no longer self-approve a residual. A mutation now covers "the factory returns an unconnected socket". |
| R3 CR3 (D6(b) does not catch the seam bypass) | Resolved | (b) uses `.invalid` hosts on both dialects. It asserts the `disallowed address` message (not `Could not resolve`) and that the fake resolver was invoked. The `defaultResolveHost` mutation must turn (b) red as well as (a). Under that mutation a `.invalid` host yields `Unresolvable("Could not resolve host ...")` (`ContentSourceEgressOps.scala:106-108`), so (b) does go red. |
| R3 notes | Resolved | `ConnectTarget`'s host is diagnostic only (D1). The `RefinementEgressFixture` comment is fixed under D7 and task 2.5. D8 now comes last. |
| R1 and R2 items | Remain resolved | The cancel pinning (D5 plus scenario), the MySQL loop that never substitutes `head` (D4 plus mutation (g)) and the IP-literal handling are all still present. |

#### New ground-truth checks

- **pgjdbc `PGStream.createSocket` (`skeptic-src/.../PGStream.java:255-283`):** the lookup sits inside `if (!socket.isConnected())`. A pre-connected socket therefore skips it, and `HostSpec.shouldResolve()` (`HostSpec.java:65-71`) reads only system properties, no DNS.
  - The only other lookup is `localSocketAddress` (`:258-260`), which Helio never sets. D3 names it in its stop clause.
- **Every pgjdbc stream goes through the same factory instance:**
  - SSL wrapping (`MakeSSL.java:40`) wraps the already-connected socket with the configured hostname, so TLS and SNI are unchanged.
  - The SSL-fallback streams (`ConnectionFactoryImpl:603,635,696`) reuse the factory, and so does the cancel stream (`QueryExecutorBase`, `new PGStream(pgStream.getSocketFactory(), ...)`).
  - The factory is built per connection in `openConnectionImpl` (`ConnectionFactoryImpl:336`) through `ObjectFactory.instantiate`, which tries `getConstructor(Properties.class)` first (`ObjectFactory.java:49-55`).
  - With `loginTimeout=0` (`SqlConnectorDriver.scala:100`), `Driver.connect` calls `makeConnection` on the calling thread (`Driver.java:303-305`). The thread-local capture in the constructor is therefore sound.
- **Connector/J cancel:** `CancelQueryTaskImpl:95` builds `new NativeSession(hostInfo, session.getPropertySet())`, so the `PropertySet` instance is the same. `DefaultPropertySet` does not override `equals`/`hashCode` (a grep finds only a `String.equals`). The identity-keyed weak map in D5 is feasible.
- **Single resolution and no TOCTOU gap:**
  - `checkResolvedHost` (`ContentSourceEgressOps.scala:95-113`) refuses if *any* resolved address is blocked, and today returns only `addresses.head`. D2 surfaces the whole array.
  - Under D3 and D4 the TCP destination is always a member of that array and is re-checked by the predicate. No second lookup remains, so no rebind window exists.
- **D7 completeness (my grep):** I looked for every test that feeds a SQL path a non-local resolver.
  - `SqlConnectorConfigShapeSpec`'s `publicResolver` is used only on paths refused before the gate or the driver (unknown dialect, shape refusal).
  - `SqlConnectorEgressGuardSpec`'s public addresses are used only with `checkConfigEgress`/`checkEgressHost`, which never connect.
  - `SqlPoolSpecSupport.resolvePublic` feeds pools built on the `FakePgJdbc` opener, which makes no real connect.
  - The service-level specs (`SqlTlsRunStatusSpec`, `SqlTlsModeEditSpec`, `SqlDirectClaimFixture`, `SqlSourcePoolingServiceSpec`, `SourceRowsSqlSpec:66`) use `defaultResolveHost("localhost")` with `admitLocalhost`. Pinning to `head` matches what pgjdbc's `getByName` picks today, so they keep working.
  - **Result:** nothing outside D7's list would dial out.
- **Spec delta:** the header matches baseline `openspec/specs/outbound-egress-guard/spec.md:98`. All four baseline scenarios are kept, and the new scenarios cover the seam, cancel, failover and the blocked classes.
- **File size:** `SqlConnectorDriver.scala` is 373 lines and `SqlEgressSocketFactories.scala` is 95, so D8's placement is feasible.

#### AC trace

| AC | Covered by |
| --- | --- |
| AC1 (every connect path through the seam, destination a validated address) | D1-D4, D2, D5. Connect paths verified in earlier rounds. |
| AC2 (production rules do not weaken; a rebind cannot reach an internal address) | Policy unchanged (non-goal), the predicate re-check in D3/D4, D6 (b) and (c) |
| AC3 (per-class fake-resolver proof for both dialects; bypass mutation goes red) | D6 (b) plus the `defaultResolveHost` mutation |
| AC4 (seam usable from a test) | D6 (a): a `.invalid` name reaches `127.0.0.2` |
| AC5 (any residual lookup documented) | None remains on the destination path; D3 and D5 stop clauses cover the rest |

### Verdict: CONFIRM

### Non-blocking notes

1. **`SqlEgressSocketFactoriesSpec.scala:78` and `:83` are missing from D7's inventory.** They call `new PgEgressSocketFactory().createSocket()` and the `(InetAddress, port)` overload directly. Under D3, a factory with no target refuses, and `:78` does not compile if the no-arg constructor is removed. These are legitimate changes (they become spec (d) cases). Task 3.3 will surface them, but the PR should list them next to the D7 changes.
2. **D3 does not say what the four host/port `createSocket` overloads do.** pgjdbc never calls them (a grep of the sources finds only `MakeSSL`'s SSL-factory overload). To meet the spec's "refuse any connect whose target is not the pinned address", they should either pin-check or refuse, never connect to an arbitrary non-blocked address.
3. **Timeouts differ slightly from pgjdbc's own.** pgjdbc passes each stream a *remaining* connect timeout (`ConnectionFactoryImpl:208`), and the cancel stream uses `cancelSignalTimeout`. A constructor-captured `connectTimeout` (default 10 s; `cancelSignalTimeout` is also 10 s) can therefore over-wait across SSL-fallback retries. This is acceptable, but the doc comment should note it.
4. **D6 does not name the test that catches the "pinned address skips the predicate" mutation.** The executor should record which case goes red, for example a `connectIsBlocked` stricter than the gate.
5. Cosmetic: `tasks.md` still has an empty "Standing Constraints (none yet)" heading.
