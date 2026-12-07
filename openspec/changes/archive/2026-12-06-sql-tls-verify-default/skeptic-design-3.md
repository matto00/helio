## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24 on `bug/sql-tls-verify-default/HEL-1864` (cwd guard: READY). The planning
artifacts are untracked in the change dir. `openspec validate sql-tls-verify-default --strict` reports "Change
'sql-tls-verify-default' is valid". I used the driver sources under
`/home/matt/Development/helio/.concertino/scratch/HEL-1864/skeptic3-src/{pg,my}` as read-only reference.

### What I verified (with evidence)

**D4 carrier: I traced all eight surfaces through the real code. Both pieces together give 422 and the curated message
on every one.**

Common entry point: `connect` throws the typed exception. Both read paths catch it:
- Unpooled: `runGuarded`'s `Try` (SqlConnectorDriver.scala:220-223) wraps `withConn`, and `withConn` calls `connect`
  (line 193).
- Pooled: `SqlPooledAccess.withConnection` calls `registry.opener` → `connect` (SqlPooledAccess.scala:46;
  SqlPoolRegistry.scala:27), and it does so inside that same `Try`.

In both cases the result is `Left(SqlTlsRefusedException)` as a `Throwable`.

| Surface | Path in code | Result with D4's two pieces |
|---|---|---|
| Run `errorLog` | EngineSourceLoadOps.scala:123 → `fetchPooled` (new arm, beside :315) → `Future.failed(SourceReadLimitException(forSource(name, msg)))` → PipelineRunTerminalWrites.scala:107 `case limit: SourceReadLimitException => limit.getMessage` | `Source "<name>": <msg>`. `forSource` names the source only because `isLimitError` gains the equality (SourceReadLimits.scala:77-78). |
| Dry run | PipelineRunTerminalWrites.scala:129 → `executionFailureError` (PipelineRunSupport.scala:44-45, or :43 via the cause when a step wraps it) → `fromThrowable` → `UnprocessableEntity` | 422 |
| Step/Output preview | PipelineRunPreview.scala:214, :305 → `executionFailureError` | 422 |
| Sample | `SourceSampleService` → `engine.loadRowsWithStats` → `loadInUnit` → the same SQL branch; the recover at SourceSampleService.scala:151-154 comes before the exact-class IAE→502 arm | 422 |
| Refresh | `/api/sources/:id/refresh` (SourcePreviewRoutes.scala:99) → `refreshSql` → `inferSchemaPooled` → `executePooled` → `failureMessage` (new arm) → `SourceReadRefusal.connectorFailure` (SourceRefreshPreviewOps.scala:44) → `isLimitError` | 422. `/api/data-sources/:id/refresh` rejects SQL outright (DataSourceRefreshOps.scala:47), so it is not a second path. |
| Source preview | SourceRefreshPreviewOps.scala:81-86, same path as refresh | 422 |
| Infer | SourceInferTestOps.scala:17-18 → `inferSchema` → `execute` → `failureMessage` → `connectorFailure` | 422 |
| Analyze-proposal | PipelineProposalAnalyze.scala:283-284 → `inferSchema` → `connectorFailure` | 422 |
| Create / config-edit `fetchError` | `CreateSourceEnvelope.build:48-54` forwards the `Left` text | Verbatim |
| Connection test | `ConnectionTest.run` forwards `Left`. `SqlConnectionProbe.test`'s `.left.map` (SqlConnectionProbe.scala:26-36) is the one other special-case site. | Verbatim |

`SqlEgressRefusedException` is special-cased in only two places: `failureMessage` (:241) and `SqlConnectionProbe` (:27).
D4's "every `.left.map`" therefore means exactly those two, and nothing is missed. `SqlConnectorDriver.fetch` (the
unpooled engine read) has no caller in `src/main`; the engine uses only `fetchPooled`. D4's hedge "if it exists
separately" is harmless.

**Driver behaviour behind the D4 triggers (re-checked, holds).**

*pgjdbc*
- `MakeSSL.convert` wraps a handshake `IOException` as `PSQLException("SSL error…", ex)`, so the cause is an
  `SSLException` (MakeSSL.java:51-54).
- `verifyPeerName` runs outside that try (:62-63, :89). `ConnectionFactoryImpl.openConnectionImpl` falls back only for
  `PREFER`/`ALLOW` (:367-389) and does not catch `RuntimeException` (:416-451).
- A custom `sslfactory` goes through `ObjectFactory.instantiate(..., true, sslfactoryarg)` (SocketFactoryFactory.java:56-71).

*Connector/J 8.3.0*
- The no-`CLIENT_SSL` refusal is `UnableToConnectException(Messages.getString("MysqlIO.15"))`, raised before the
  `CLIENT_SECURE_CONNECTION`/`CLIENT_PLUGIN_AUTH` checks (NativeAuthenticationProvider.java:148-157).
- A TLS `IOException` becomes `CJCommunicationsException(e)` (NativeProtocol.java:379-381). `connectOneTryOnly` and
  `translateException` keep the cause (ConnectionImpl.java:977-994; SQLExceptionsMapping.java:63-79).
- The `VERIFY_IDENTITY` + `fallbackToSystemTrustStore` + no-URL combination initialises the TrustManagerFactory from
  the JVM store (ExportControlled.java:182-195, 558-559).

**D5 helio-mcp changes against the backend PATCH and create paths: coherent.**

*`update_data_source`*
- Today its strict zod schema (updateDataSource.ts:24-46) refuses `tlsMode` as "not editable", which is the round-2 CR2
  defect. D5 and task 4.3 now add `tlsMode`, update the description, drop the "create-only" wording, and add
  `tlsWarning`.
- Backend side: `SourceConfigEditService.plan` overlays the patch on `SqlSourceConfigPayload.fromDomain(stored)`, then
  runs `SourceConfigValidation.sql` → `toDomainChecked` (SourceConfigEditService.scala:64-68; SourceConfigValidation.scala:29).
- So with `SqlEditable` + `tlsMode`, a bad value is a 400 naming `tlsMode`, and `null` removes the key, which then
  reads as `verify`. `shaping = changed.contains("query")`, so a `tlsMode`-only edit never fetches.
- The response is `CreateSourceResponse{source}`, and `source.config` carries `tlsMode` because `fromDomain` writes it
  (DataSourceResponses.scala:200). An MCP-side `tlsWarning` is therefore derivable.

*`create_pipeline`*
- The inline-root `config` is `z.record(z.unknown())` (pipelines.ts:53), and the SQL branch maps fields into
  `createSqlDataSource` → `POST /api/sources` (pipelinesHandlers.ts:105-116; helioApi/sources.ts:252-279).
- Forwarding `tlsMode` there, and adding it to `createSqlDataSource`'s input and body, reaches the same
  `SqlSourceConfigPayload` that create validates.
- The full `list_data_sources` passes backend items through unchanged (readLists.ts:55-61), so `tlsMode` is present to
  derive `tlsWarning` from.

**Prior change requests**

| Round | CR | Status now |
|---|---|---|
| 1 | CR1: typed triggers + MySQL mismatch test | Fixed. D4 triggers 2/3/5, D6, task 1.2. |
| 1 | CR2: Verify-only classification | Fixed. D4, the spec scenario "Insecure failures keep the generic message", D6. |
| 1 | CR3: carrier/status per surface | Fixed. See round 2 CR1. |
| 1 | CR4: which MCP listings warn | Fixed. D5 and the spec state lean/full/workspace-context scope. |
| 2 | CR1: engine surfaces need the `fetchPooled` arm, not just `isLimitError` | Fixed. D4 now requires both pieces, and the table above confirms each surface. |
| 2 | CR2: helio-mcp `update_data_source` / `create_pipeline` | Fixed. D5, task 4.3, the spec "MCP update can switch the mode". |
| 2 | CR3: warning visible with the settings form closed | Fixed. D5, task 3.3, the spec "Detail panel warns with settings closed". The `pagingWarning` precedent exists at SourceDetailPanel.tsx:257-266. |
| 2 | CR4: `sql-connection-pooling` delta | Fixed. The MODIFIED requirement header matches the base exactly, both base scenarios are kept, and "TLS mode change closes the old pool" is added. |

Round-2 non-blocking notes are all taken:
- `TestTrust` carries the password.
- The factory uses a `(Properties)` constructor.
- Both classes are top-level `final class`es.
- The MySQL greeting flags are specified.
- Trigger-1 is recorded as an accepted trade-off.
- The message uses the literal `tlsMode`.
- D7 cites V96/V119.

I also checked that the three MODIFIED `source-config-edit` requirements keep every base scenario title. I diffed them
with awk; each requirement only adds scenarios.

**Other checks**
- Owner rulings: each is implemented.
  - (1) The D7 migration covers it, with the NO FORCE/FORCE bracket. `source_type IN (... 'sql' ...)` (V106:140) and
    `config` is jsonb (DataSourceRepository.scala:266). V154 is the latest on origin/main.
  - (2) Covered: create surfaces, PATCH, owner-only through `findByIdOwned`, the warning surfaces, wording,
    `prefer`/`PREFERRED`, and the no-TLS MySQL proof.
  - (3) Covered: JVM default store, with the test seam `private[connectors]` and unreachable from config.
- The four schemas named exist and carry the SQL config. `pipeline-proposal.schema.json:54` is prose, as D5 says.

### Verdict: REFUTE

### Change Requests

1. **D6 and tasks 1.x/5.2: plan the existing SQL test suite. The new default breaks it, and the plan never mentions
   that.**

   Every existing spec that builds a `SqlSourceConfig`/`SqlSourceConfigPayload` without `tlsMode` and connects to the
   non-TLS zonky embedded Postgres will default to `Verify` and be refused. By grep, about 25 test files combine
   `SqlConnectorDriver.`/`SqlSource(` with an embedded Postgres. Examples:
   - `SqlConnectorDriverSpec`, `SqlReadLimitSpec`, `SourceRowsSqlSpec`
   - `SqlSourcePoolingServiceSpec`, `SourceSampleServiceSpec`, `RowCapCreateAndSampleSpec`
   - `SqlSourceReadLimitEngineSpec`, `InProcessPipelineEngineConnectorsSpec`
   - `PipelineAnalyzeProposalRoutesSupport`, `SourceServiceSupport`

   Three existing tests pin exactly the behaviour this change removes:
   - `SqlConnectorDriverSpec.scala:73-76` asserts the MySQL URL includes `useSSL=false` and
     `allowPublicKeyRetrieval=true`.
   - `SqlConnectorTlsSpec.scala:69-77`, "use TLS through SqlConnectorDriver.connect (driver default sslmode=prefer)",
     connects with a default config to a self-signed, TLS-enabled embedded Postgres. Under the new default it is
     refused.
   - The two `sslmode=require` cases in that spec (:59-66, :80-86) override `sslmode` on top of
     `connectionProperties`. Under D2, those Properties will now also carry Helio's validating `sslfactory`, so the
     self-signed handshake fails.

   Without a stated plan, the executor will meet about 25 red specs in the gate run. The fix will then be a bulk fixture
   edit that the evaluator cannot tell apart from a fixture changed to hide a defect. It could also take a worse
   route, such as a global trust-store property, which D6 forbids.

   Add to D6 and the tasks:
   - (a) Existing specs that connect to the non-TLS embedded Postgres switch to `tlsMode = Insecure` through one shared
     test helper, because embedded Postgres offers no TLS. Name the files, or the grep that finds them, so the
     evaluator can check the diff against that list.
   - (b) Rewrite `SqlConnectorDriverSpec:73-76` against the new `SqlTls` mapping. Do not just delete it.
   - (c) Say what happens to the three `SqlConnectorTlsSpec` cases:
     - the "driver default prefer" case becomes `Insecure` (still TLS);
     - a `Verify` case against the same real self-signed TLS Postgres must be refused with `SqlTlsRefusedException`;
     - the `require` cases build their Properties without the Verify factory, or move to `Insecure`.

   On (c): that harness is a real TLS server already in the repo. It gives a stronger refusal proof than the fake alone,
   and with `testTrustStore` plus CN=localhost it can be an end-to-end `Verify` positive control in which a query
   actually runs. It mints its certificate with `openssl` and cancels where that is missing, so keep the keytool-based
   fakes as the always-on proof.

### Non-blocking notes
- **Two codecs, not one.** D1 says "the codec grows from `jsonFormat8` to `jsonFormat9`". There are two:
  DataSourceConfigCodec.scala:19 (stored config) and DataSourceProtocol.scala:44 (wire). Both must change. A missed one
  fails to compile, so this is self-correcting.
- **`create_pipeline` result.** With an `insecure` inline SQL root, the `create_pipeline` result carries no
  `tlsWarning`. The spec scopes MCP warnings to `create_sql_data_source`, `update_data_source` and the full listing, so
  this is consistent. Adding `tlsWarning` here would match ruling 2's "MCP output" more fully.
- **Rolling-deploy residual, second half.** An old instance that serves a config PATCH during the overlap re-serialises
  the config with the old 8-field format and drops `tlsMode`. A grandfathered `insecure` source edited there would
  silently become `verify` and stop connecting. The window is short, like the residual D7 already accepts. Worth one
  sentence in D7.
- **Seam fixtures.** Existing seam fixtures under `shared-test-fixtures/source-config-edit/` and `row-cap/` hold SQL
  config response shapes. They will gain `tlsMode`, because `fromDomain` writes it. Expect seam-spec churn, and treat
  it as legitimate: the contract changed.
- **Spec surface list.** The spec requirement "A TLS failure names the opt-out" lists the surfaces but not
  analyze-proposal. D4 covers it and the code path gives 422. Optional to add.

`head_sha` reviewed: 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24.
