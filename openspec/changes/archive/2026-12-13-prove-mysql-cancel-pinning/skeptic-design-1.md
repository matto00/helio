## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `112445887288de4e2ef3f4d7ae35e851ed9a0336` (change dir untracked). Spawn-cwd guard: `READY`.

### What I verified (with evidence)

- **Connector/J cancel mechanics (D-context claim): correct.** `com/mysql/cj/CancelQueryTaskImpl.java` (8.3.0 sources, extracted to
  `.concertino/scratch/HEL-2101/cj-src/`): with `queryTimeoutKillsConnection=false` a new thread takes
  `synchronized (localQueryToCancel.getCancelTimeoutMutex())`, builds `new NativeSession(hostInfo, session.getPropertySet())`
  (same `PropertySet` instance), `connect`s with the original host/user/password/db, sends `COM_QUERY "KILL QUERY " + origConnId`
  via `sendCommand(..., false, 0)` (reads the reply), `forceClose()`s, and only then `setCancelStatus(CANCELED_BY_TIMEOUT)`, still
  inside the mutex. Any throwable goes to `caughtWhileCancelling`.
- **ERR 1317 release is how the statement actually ends (the question asked): yes.** Connector/J never polls `cancelStatus`
  while the query runs; the original thread is blocked reading the socket. `NativeProtocol.sendQueryPacket` (`:1125-1135`) on a
  `CJException` calls `callingQuery.checkCancelTimeout()`, which (`AbstractQuery.java:124-131`) synchronizes on the same
  `cancelTimeoutMutex` and throws `CJTimeoutException` when status is `CANCELED_BY_TIMEOUT`; `StatementImpl.executeQuery`
  (`:1186-1187`) translates it to the JDBC timeout exception. Because the cancel thread holds the mutex from before its connect
  until after `setCancelStatus`, an ERR the KILL triggers can never be judged before the status is set: the design is race-free
  regardless of whether the fake sends the KILL's OK or conn 1's ERR first. Without a server reply the statement never ends
  (socketTimeout default 0), so the fake's bounded stall cap is required, as D1 says.
- **Pin under test is the code path the spec exercises.** `SqlEgressSocketFactories.scala:148-191`: the cancel thread has no
  thread-local target, so `targetFor`'s `None` branch (`pins.get(pset)`) is the only thing that lets it connect; the port check
  (`portNumber != target.port`) and per-address `EgressValidatingSocket(Some(target.predicate))` apply. `SqlConnectorDriver.connect`
  (`SqlConnectorDriver.scala:162-185`) sets `socketFactory=MysqlEgressSocketFactory` (`:104`) and runs `DriverManager.getConnection`
  under `withTarget`, so the cancel session (same pset → same `socketFactory` class) goes through the mutated method.
- **D3 mutation is the one the ticket names and turns the spec red.** "Cancel session does its own lookup" =
  `getAllByName(hostname)` in the `None` branch. For `db.cancel-e2e.invalid` that throws `UnknownHostException` (not a
  `SocketException`), swallowed into `caughtWhileCancelling`; no KILL reaches the fake; the stall runs to its 15 s cap → the
  `< 8 s`, exception-type and "second connection sent KILL QUERY" assertions all fail. The second mutation (drop the map
  lookup → refuse) fails the same way and proves the green depends on the `PropertySet` map. Both genuinely red.
- **"Only the approved address, no real DNS".** The resolver is the only lookup that can succeed for a `.invalid` name (HEL-2088
  D6 convention); the positive proof is that the KILL connection is accepted by the fake bound to exactly `127.0.0.2` with
  `KILL QUERY <id of conn 1>`, exactly two accepts, and the injected resolver asked once for that name (`resolveConfigEgress` →
  `checkEgressHost` → one `checkResolvedHost`). A green run is impossible if the cancel used any lookup of its own, since that
  lookup cannot answer. Adequate for AC1.
- **Spec delta.** Diffed the delta's requirement block against `openspec/specs/outbound-egress-guard/spec.md`: the only change is
  the proof-level NOTE (both dialects real-timeout; PG claim matches the existing real-timeout case in `SqlHostSeamCancelSpec`).
  `openspec validate prove-mysql-cancel-pinning --strict` → `Change 'prove-mysql-cancel-pinning' is valid`.
- **Scope.** Test-only; every AC has a task (AC1 → 1.2/2.1, AC2 → 2.2/2.3, AC3 → D1/D2 finally + 2.5). No placeholders blocking
  implementation; the open item (exact connect-time query set, exact SQLState) is deliberately a probe step (1.1) with evidence.
- **Stop rule.** Present in D1 (explicit "STOP and return ESCALATION", forbids splitting to dodge it) and task 1.2, with
  alternatives in Risks. Adequately placed; see note 3 for sharpening.

### Verdict: CONFIRM

### Non-blocking notes

1. **The `127.0.0.1` same-port sentinel is a guard no planned mutation can turn red.** With a `.invalid` host, neither D3
   mutation can reach any address, so "the 127.0.0.1 listener accepted nothing" stays green under both red runs; the red comes
   from the positive assertions only. Per the repo's red-vs-guard practice, either label it in the spec as a guard (redundant with
   the positive KILL-on-127.0.0.2 assertion), or add one cheap third mutation that makes it red (e.g. the `None` branch returns a
   target of `127.0.0.1` at the pinned port: the permissive predicate lets it connect, the sentinel sees an accept).
2. **Record the mutation diff in each red `.txt`.** D3 allows two shapes ("`targetFor` gains a host parameter, or the mutation
   lives in `connect`"); the committed evidence should carry the exact diff so a reviewer can confirm it was the named mutation
   and that the first (thread-local) connect was untouched.
3. **Take the size decision at the end of task 1.1, before 1.2.** The probe is where the connect-time query set (`SELECT @@...`
   variable fetch, `SET NAMES`/`character_set_results`, autocommit, EOF vs `CLIENT_DEPRECATE_EOF` result framing, server-version
   floor in the greeting) becomes known; escalating there is cheaper than discovering 400+ lines mid-1.2. Note the cancel session
   itself only does `NativeSession.connect` + KILL (no `loadServerVariables`), so the connect-time queries come from the first
   connection only.
4. **Specify the fake's reply at the stall cap** (ERR or close) so the red run ends deterministically and the red output names
   a clear cause; either choice keeps the spec red.
5. **Task 2.5 thread check:** Connector/J's `AbandonedConnectionCleanupThread` is JVM-global and outlives the spec; the
   leak check should target the fake's accept/session threads and ports by name, not "no extra threads".
6. D2 does not state the new spec's package path; by analogy it belongs in `backend/src/test/scala/com/helio/domain/connectors/`.
   `FakeMysqlTlsServer`'s flag set is in the `connectors` test package, so "reuse" from `testsupport` means copying the constant.
