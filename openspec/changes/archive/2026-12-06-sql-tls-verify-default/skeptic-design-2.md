## Skeptic Report — design gate (round 2, skeptic-design-2.md)

I reviewed HEAD 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24 on `bug/sql-tls-verify-default/HEL-1864`. The planning artifacts are
untracked in the change dir. For driver sources I extracted my own copies of the coursier source jars to
`/home/matt/Development/helio/.concertino/scratch/HEL-1864/skeptic3-src/`:

- pgjdbc 42.7.13, all files.
- mysql-connector-j 8.3.0, all of `com/`.

I did this because the earlier extract held only 17 pgjdbc files, which is not enough to trace the call chain.

### What I verified (with evidence)

**Postgres classes in D2/D4: instantiable, invoked as the design says, and the exception reaches `connect`. These claims hold.**

*How the classes are loaded and constructed*
- `sslfactory` goes through `SocketFactoryFactory.getSslSocketFactory` (SocketFactoryFactory.java:56-71). Any class name
  other than the two LibPQFactory names goes to `ObjectFactory.instantiate(SSLSocketFactory.class, name, info, true,
  sslfactoryarg)`.
- `instantiate` (ObjectFactory.java) picks the constructor in this order:
  1. a `(Properties)` constructor, if there is one;
  2. otherwise a `(String)` constructor, which receives `sslfactoryarg` (null when unset);
  3. otherwise the no-arg constructor.
- The class is loaded by `ClassUtils.forName` with `DRIVER_FIRST`, meaning the driver loader and then the context
  loader. build.sbt:109-110 forks both `run` and `Test`, so a Helio class on the same app classpath resolves.

*The SSL factory base classes*
- `WrappedFactory` is a public abstract class with a `protected SSLSocketFactory factory` field. Its layered
  `createSocket(Socket, host, port, autoClose)` delegates to that field, which is what `MakeSSL.convert` calls
  (MakeSSL.java:40-41).
- `DefaultJavaSSLFactory` is exactly `factory = SSLSocketFactory.getDefault()`.

*The hostname verifier*
- `sslhostnameverifier` is honoured only when the sslmode is `verify-full` (`SslMode.verifyPeerName`, SslMode.java:59-60;
  MakeSSL.java:60-63).
- It is loaded with `instantiate(HostnameVerifier.class, name, info, false, null)` (MakeSSL.java:79), so it needs a
  `(Properties)` or a no-arg constructor.
- `PGjdbcHostnameVerifier` and its `INSTANCE` are public (PGjdbcHostnameVerifier.java:31,34).

*How the verifier's exception reaches `connect`*
- `hvn.verify(...)` (MakeSSL.java:89) is not wrapped in a try. A `RuntimeException` thrown there leaves `convert`, then
  `enableSSL`.
- `tryConnect` catches `Exception` only to close the stream, then rethrows (ConnectionFactoryImpl.java:312-314).
- `openConnectionImpl` catches only `ConnectException`, `IOException` and `SQLException` (lines 416-451), so it is not
  caught there.
- `ConnectionFactory.openConnection` (line 52) and `PgConnection` do not catch it either. The catch at
  PgConnection.java:418 runs after `openConnection` and rethrows anyway.
- `Driver.connect` catches it at lines 317-329 and throws `PSQLException("Something unusual...", UNEXPECTED_ERROR, ex2)`
  with the verifier's exception as its cause.
- With `loginTimeout=0` (SqlConnectorDriver.scala:96) the connect stays on the calling thread. A bounded cause-chain walk
  therefore finds `SqlTlsHostMismatchException`.
- This happens after the handshake and before `sendStartupPacket`, so no credentials have been sent.

*The no-TLS case*
- The "server answered N" refusal is `PSQLException(GT.tr("The server does not support SSL."), CONNECTION_REJECTED)`
  (ConnectionFactoryImpl.java:689-705, for both `E` and `N`).
- It propagates as a `SQLException`. With `sslmode=verify-full` there is no fallback branch at lines 367-377.

**Driver localizers in D4: reachable and public. These claims hold.**
- `org.postgresql.util.GT` is a `public class` with `public static String tr(String, Object...)`. It translates through
  the same `ResourceBundle` and `MessageFormat`, so a runtime call gives exactly the message the driver produced.
- `com.mysql.cj.Messages` is a `public class` with `public static String getString(String key)` (Messages.java:40,78).
  `MysqlIO.15` is "SSL Connection required, but not provided by server." (LocalizedErrorMessages.properties:275).

*How the MySQL no-TLS refusal reaches `connect`*
- `NativeAuthenticationProvider.java:148-150` throws `UnableToConnectException(Messages.getString("MysqlIO.15"))`.
- `connectOneTryOnly` rethrows it (ConnectionImpl.java:957-963), and `createNewIO` lets it pass, because it is not a
  `SQLException`.
- The `ConnectionImpl` constructor's `catch (Exception ex)` creates a `SQLException(..., ex, ...)` with the original as
  its cause (lines 448-456).
- So the original exception, with its exact message, is in the cause chain.

*How the MySQL hostname mismatch reaches `connect`*
- It is `new IOException(CertificateException)` (ExportControlled.java:231-236), inside the chain as D4 says.

**Prior change requests (round 1)**

| Prior CR | What it asked | Status |
|---|---|---|
| CR1 | Typed triggers, and a MySQL hostname-mismatch test with a trust seam | Addressed. D4 triggers 2/3/5; D6 and task 1.2 cover the MySQL mismatch case and the `testTrustStore` seam. |
| CR2 | Classify a failure as a TLS refusal only under `Verify` | Addressed in D4, the spec scenario and D6. |
| CR3 | Name the carrier and the status on each surface | Only partly addressed. See Change Request 1 below. |
| CR4 | State which MCP listings carry the warning | Addressed in D5 and the spec. |

The round-1 non-blocking notes were also taken:
- `buildConfig` always sends `tlsMode`.
- The `sslfactory` seam.
- The message wording now covers a server with no TLS.
- `'"insecure"'::jsonb` in the migration.
- The new logic goes in `SqlTls.scala`.

**Other claims re-checked against main**
- `SqlInferRequest` wraps `SqlSourceConfigPayload` (DataSourceRequestModels.scala:76), so infer, test and create all
  honour `tlsMode`.
- Assistant `test_connection` goes through the same payload, so the no-edit non-goal on `AssistantToolExecutor` holds.
- The `SqlPoolRegistry` opener calls `connect` directly, with no wrapper pool library in between. A typed exception
  from `connect` therefore reaches `runGuarded` as `Left(e)`.
- `SqlConnectionProbe.test`'s `.left.map` is the `testConnection` site.
- `CreateSourceEnvelope` and `ConnectionTest` only forward the `Left` text, so create and test `fetchError`/`error` carry
  it verbatim once `failureMessage` and the probe map it.
- The migration facts hold:
  - V154 is the latest migration.
  - V119 uses the `data_sources` NO FORCE/FORCE bracket.
  - `FlywayNonSuperuserAssertions.scala` exists.
- The `source-config-edit` MODIFIED requirements keep every base scenario. I checked this with a script that diffs the
  scenario titles per requirement.

### Verdict: REFUTE

### Change Requests

1. **D4 (carrier), task 2.4: extending `SourceReadLimits.isLimitError` does NOT give 422 or a source-named `errorLog` on
   the engine surfaces for a SQL source. The design's stated mechanism is false for SQL.**
   - D4 says `EngineSourceLoadOps` "wraps it as a source-named `SourceReadLimitException`". Only the REST branch
     consults `isLimitError` (EngineSourceLoadOps.scala:106).
   - The SQL branch wraps every `Left` as `new IllegalArgumentException(err)` (EngineSourceLoadOps.scala:124) and never
     looks at `isLimitError`. From there:
     - A run's `errorLog` becomes "Pipeline execution failed" (PipelineRunTerminalWrites.scala:107 recognises only
       `SourceReadLimitException`).
     - Dry run and step/Output preview become the generic 422 (PipelineRunSupport.scala:46).
     - The sample route becomes **502**, because SourceSampleService.scala:155-157 maps an exact-class
       `IllegalArgumentException` to `BadGateway`.
   - D4's first option ("returning `Left(SqlTls.RefusedMessage)` verbatim" from `fetchPooled`/`fetch`) therefore fails
     the spec scenarios "Run error names the opt-out" and "Sample route answers 422". Only its parenthetical alternative
     works.
   - Make it one instruction, not two:
     - In `fetchPooled`, `case Left(SqlTlsRefusedException(..)) => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(source.name, SqlTls.RefusedMessage)))`.
       This mirrors the `SqlReadLimitException` arm at SqlConnectorDriver.scala:315.
     - Or add an `isLimitError` check to the SQL branch at EngineSourceLoadOps.scala:124.
   - Correct the narrative sentence. The `isLimitError` equality is still needed: it makes `forSource` name the source,
     and it makes `connectorFailure` answer 422 on refresh, preview, infer and analyze-proposal. Those go through
     `SourceReadRefusal.connectorFailure`, where the extension alone is sufficient.

2. **D5, spec "Only the owner controls the opt-out", tasks 4.x: helio-mcp's own config-PATCH and inline-root paths
   block or drop `tlsMode`, while the curated failure message tells the caller to set it.**
   - `update_data_source` validates `config` with a `.strict()` zod schema whose SQL keys are only `query` and `rowCap`
     (helio-mcp/src/tools/updateDataSource.ts:38-45, and the description text at line 104).
   - A call with `{tlsMode: "insecure"}` is refused before any request. The error is "tlsMode: not editable (... cannot
     be changed after the source is created)" (lines 55-64), which is false after this change.
   - `create_pipeline`'s inline SQL root maps fields one by one into `createSqlDataSource` and drops any `tlsMode`
     without a word (helio-mcp/src/tools/pipelinesHandlers.ts:105-116).
   - The result: an MCP agent that creates a `verify` source against an RDS or Supabase host gets `fetchError` = "set
     the source's TLS mode to "insecure"". It cannot do that through `update_data_source`, and the tool tells it the
     field is create-only.
   - The owner ruling makes `tlsMode` "editable later via config PATCH". `update_data_source` is helio-mcp's wrapper of
     exactly that PATCH.
   - Add to D5 and tasks 4.x:
     - `update_data_source` accepts `tlsMode` (enum) and lists it in its description.
     - Its result carries `tlsWarning` when the updated source is `insecure`.
     - The `create_pipeline` inline SQL root forwards `tlsMode`.
     - Tests for each.
   - Or state an explicit, owner-acknowledged scope exclusion. Silence is not acceptable here, because the curated
     message instructs an action these tools refuse.

3. **D5, spec "Only the owner controls the opt-out, and it is always visible", task 3.2: the UI warning is visible only
   inside the collapsed Edit-settings form.**
   - `EditSourceSettingsSql` renders only while `isEditingSettings` is true (SourceDetailPanel.tsx:248-249).
   - Under the design, each grandfathered source (every existing SQL source) shows its warning only after the owner
     clicks "Edit settings".
   - Ruling 1 says each existing source "shows the insecure warning". The AC requires a *visible* warning. The
     requirement's own title says "always visible".
   - The sibling precedent shows a REST source's `pagingWarning` on the detail panel outside edit mode
     (SourceDetailPanel.tsx:257-264) and as a badge in the list (SourceListTable.tsx:160-161).
   - Require the warning on the source detail panel whenever an `insecure` SQL source is shown, not only in edit mode,
     using the same pattern and tokens as the paging warning. Keep it in the settings form too.
   - Add a Jest test that the warning renders with the form closed. A list badge is optional; see the notes.

4. **Missing contract delta: `openspec/specs/sql-connection-pooling/spec.md:24` lists the pool fingerprint as
   "(dialect, host, port, database, user and password)".**
   - D3 adds `tlsMode` to the fingerprint. The new `sql-connection-tls` requirement "A pool never crosses TLS modes"
     sits beside a base requirement whose list will then be wrong.
   - Add a MODIFIED delta for `sql-connection-pooling` that puts `tlsMode` in that list. Keep every existing scenario.

### Non-blocking notes
- **Test trust seam password (MySQL).** With `trustCertificateKeyStoreUrl` set and no `trustCertificateKeyStorePassword`,
  Connector/J loads the store with `new char[0]` (ExportControlled.java:550-555). `testTrustStore: Option[Path]` carries
  no password. Either generate a password-less PKCS12, or have the seam also set the password property. Expect this to
  surface in the red run.
- **pgjdbc constructor precedence.** `instantiate` prefers a `(Properties)` constructor and then does not pass
  `sslfactoryarg` as a String. Either give `SqlTlsPgSslFactory` only a `(String)` constructor, or read
  `sslfactoryarg` from the Properties.
- **Class shape for the verifier and factory.** Both must be top-level classes with public constructors, not Scala
  `object`s, and should be registered as `classOf[..].getName`.
- **MySQL fake greeting.** It must advertise `CLIENT_SECURE_CONNECTION` and `CLIENT_PLUGIN_AUTH`. Without them the
  "insecure + no CLIENT_SSL" case fails on a different `UnableToConnectException` (NativeAuthenticationProvider.java:151-156).
- **Trigger 1 is broad.** Any `SSLException` under `verify` is reported as a verification failure and answered 422,
  including a transient reset mid-handshake. That is acceptable, but say so as an accepted trade-off.
- **Message text versus spec scenario.** The scenario says the message mentions "`tlsMode` `insecure`", but
  `RefusedMessage` says "TLS mode". Align one of them so the test assertion is not ambiguous; the literal key helps API
  and MCP callers.
- **Assistant prose.** `AssistantProposalToolSchemas.scala:137` lists the SQL keys without `tlsMode`. That is harmless,
  since the default is verify and this file is not on the HEL-1862 do-not-touch list. Leaving it is fine.
- **Migration precedent.** D7 cites V106 as precedent, but V106 does not bracket `data_sources`. Cite V96/V119.
- **Possible follow-up.** A list-row badge for `insecure` SQL sources, mirroring `PagingStoppedEarlyBadge`.
