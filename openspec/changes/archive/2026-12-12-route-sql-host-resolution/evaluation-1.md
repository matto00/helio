## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: dbda0ebc4496a74324d461de170ffb8026494a2a (base a2eb694eabe5aae34a005e36ad8c80ccac61ef34, resolved live).
Backend-only diff (no `frontend/**`, `schemas/**`, `ApiRoutes.scala`; the only `openspec/**` change is this change dir).

### Phase 1: Spec Review — FAIL

The ACs are met in the code:
- AC1: `SqlConnectorDriver.connect` resolves once through the injected `resolveHost` (`resolveConfigEgress`) and pins the
  driver through `EgressConnectGuard.withTarget(ConnectTarget(...))`. PG `PgEgressSocketFactory(Properties)` returns a socket
  already connected to `validated.head`, so the `PGStream.createSocket` lookup at `:263` is skipped (checked against the
  42.7.13 sources). MySQL `MysqlEgressSocketFactory.connect` replaces `getAllByName` with the pinned list (checked against
  the 8.3.0 `StandardSocketFactory.connect`). Every connect path goes through `connect`. The only other `DriverManager`
  site in main is `PipelineRunNotifyBus`, which is the app's own DB and has no factory.
- AC2: the gate still refuses when any resolved address is blocked (`ContentSourceEgressOps` changed only `Allowed`'s
  payload). Each pinned socket re-applies the predicate, and a missing target refuses. The production `isBlocked`
  default is unchanged.
- AC3/AC4: SqlHostSeamSpec, SqlHostSeamBlockedClassesSpec (24 cases, production predicate, `.invalid` hosts) and
  SqlHostSeamCancelSpec.
- AC5: no residual driver lookup remains. One divergence: MySQL's `localSocketAddress` lookup and bind were dropped, but
  Helio never sets that property and the database-name regex blocks URL injection. Not a finding.

Issues:
1. **D5's condition for the unit-level MySQL cancel proof is not met.** design.md D5 accepts a unit-level MySQL cancel
   proof only "labelled as such in spec and PR". The spec delta
   (`specs/outbound-egress-guard/spec.md`, scenario "A query-timeout cancel connects only to the validated address")
   does not label it: `grep -i unit` returns nothing. As written, the scenario reads as proven for both dialects.
2. **Task 3.1 ("without weakening any assertion") is not met for one existing test.** See Phase 2, CR2.

### Phase 2: Code Review — FAIL

Gates I ran myself (backend only; lane-constraint shards, `nice -n 19 sbt -J-Xmx3g`, lane DB `helio_hel2088`):
- `testOnly com.helio.domain.connectors.Sql*`: 274 succeeded, 0 failed, 2 canceled. The two canceled tests are
  env-gated measurement cases ("record every shape (gated by HELIO_SQL_HEAP_EVIDENCE_PATH)" and "time R1 and R2 ...
  (gated)"). `assume` cancels them when the variable is unset, so the executor's unexplained 2 cancels are explained.
- A 28-suite shard: SourceRowsSqlSpec, ReadOnlySql*, InProcessPipelineEngineConnectorsSpec, RefinementHostGateSpec,
  RefinementWiredHostGateSpec, ProposalReadLimitStatusSpec, SqlTlsRunStatusSpec, ContentSourceSupportSpec,
  CreateSourceEnvelopeSpec, RowCapCreateAndSampleSpec, SchemaInferenceRegressionSpec, SourceConfigEditSpec,
  SourceReadLimitSourceStatusSpec, SqlDirect*, SqlTlsModeEditSpec, SourceServiceSpec, RestConnectorEgressGuardSpec,
  DataSourceRoutesConnectionStaticSpec, ConnectorRegistrySpec, ConnectorSpec: 737 succeeded, 0 failed.
- Not run: the full `sbt testFull` (the shards cover every spec that references `SqlConnectorDriver`, `sqlResolveHost`,
  `EgressCheck` or the changed fixtures), and the heavy heap specs (LargeReadHeapSpec, SourceRowsAfterHeapSpec,
  SourceRowsConcurrentHeapSpec). The heap specs are env-gated and resolve `localhost` through `defaultResolveHost`, so
  they are unaffected.
- `npm run check:scala-quality`: clean. `SqlConnectorDriver.scala` went from 373 to 390 lines (soft warning only, under
  ~400). No other changed or new file is near 400 lines. `check:openspec`, `check:test-temp-dir-hygiene` and
  `check:no-credential-leak`: clean.

Independent red and mutation checks, run in a throwaway detached worktree under the lane scratch dir and then removed:
- The red commit 647a26f43 reproduces exactly what the hand-transcribed red-run-1.txt says: 34 tests, 5 failed
  ((a) for both dialects, (c) for both dialects, (g)), and the 24 blocked-class cases green on main as guards.
- Mutation M3 (MySQL loops over `getAllByName(hostname)`) turns red the same 5 tests mutations.txt lists.
- Mutation M2 (PG `createSocket()` returns an unconnected socket) turns red the same 5 tests mutations.txt lists. The
  failures do not depend on DNS (`.invalid` hosts).
- I did not re-run M1. Its outcome follows from the code: `defaultResolveHost` cannot resolve `.invalid`, so every (b)
  case gets "Could not resolve", not "disallowed address".

Brief claims checked:
- No spec dials a non-loopback address. Every `AcceptRecordingListener` bind is `require`d to be loopback. The public
  literals still in specs (`SqlConnectorConfigShapeSpec`, `SqlConnectorEgressGuardSpec:116,146`) feed paths that refuse
  before any connect (dialect refusal, or a `checkConfigEgress`/`checkEgressHost`-only call).
- No driver-side DNS decides a destination (see Phase 1).
- Production host rules did not weaken (see Phase 1, AC2).
- The `SqlConnectorRebindingSpec` re-expression ("connected only to the pinned address, zero accepts on the internal
  listener") is legitimate under D7: pinning removes the second lookup, and M5 shows the hook-strict cases still
  discriminate.

Issues:
- **CR2. `SqlConnectionPoolSpec.scala:105` no longer tests what it is named for.** "never pool a mysql-dialect source"
  now passes `isBlocked = (_, _) => true`. `SqlPooledAccess.withConnection` (`:40-43`) refuses on `checkConfigEgress`
  before `registry.poolFor` and the opener. So a *postgresql* source under the same deny-all predicate also gives
  `isLeft`, `openCount == 0` and `poolCount == 0`. A regression that sent mysql down the pooled path would stay green.
  The change was needed: `publicAddr` is now 127.0.0.1 and the source's port is 5432, so an admitted mysql read would dial
  whatever is listening on local 5432, possibly the lane's real Postgres. But replacing the test with a deny-all made it
  vacuous.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes. The diff touches only the change dir
under `openspec/changes/`.

### Overall: FAIL

### Change Requests
1. In `openspec/changes/route-sql-host-resolution/specs/outbound-egress-guard/spec.md`, scenario "A query-timeout
   cancel connects only to the validated address": state that for `mysql` it is proven at unit level, by calling
   `MysqlEgressSocketFactory.connect` on a fresh thread with the original connection's `PropertySet`
   (`SqlHostSeamCancelSpec`), not by a real query timeout, as design D5 requires. Carry the same label into the PR
   body.
2. In `backend/src/test/scala/com/helio/domain/connectors/SqlConnectionPoolSpec.scala:100-110`, make "never pool a
   mysql-dialect source" discriminating again without dialing a real port. Option (a): keep `admitAll`, point the mysql
   source at an `AcceptRecordingListener` port (`source(...)` with that port, resolver mapping to 127.0.0.1), then
   assert: the read is Left, the listener accepted the unpooled mysql connect, `server.openCount == 0` and
   `reg.poolCount == 0`. Option (b): add a control showing that a postgresql source under the same setup *does* reach
   the opener or pool. Either way, the test must go red if a mysql source is routed into `SqlPooledAccess`.

### Non-blocking Suggestions
- `SqlConnectorDriver.scala:83-86`: the `connectionProperties` doc still says a non-zero `loginTimeout` would make
  "the production denylist ... apply instead of an injected one". Under HEL-2088, a connect on a driver thread has no
  pinned target and the PG factory refuses outright. Update the sentence so the security rationale stays accurate.
- PG pins to `validated.head` only: no PG failover across several validated addresses. This matches pgjdbc's previous
  `getByName` behaviour and the design, but the doc comment could say so explicitly.
- The PR body should list each re-expressed rebinding assertion (both `SqlConnectorRebindingSpec` rebinding cases), as
  D7 requires.
