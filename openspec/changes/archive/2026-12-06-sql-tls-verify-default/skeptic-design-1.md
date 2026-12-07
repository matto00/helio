## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24 (`bug/sql-tls-verify-default/HEL-1864`). The planning artifacts are untracked in the change dir.
I read the driver sources from the coursier source jars (pgjdbc 42.7.13, mysql-connector-j 8.3.0). I extracted them to
`/home/matt/Development/helio/.concertino/scratch/HEL-1864/skeptic-src/`.

### What I verified (with evidence)

**Claims that hold**
- **One connect chokepoint.** `SqlConnectorDriver.connect` (SqlConnectorDriver.scala:144-163) is the only user-SQL
  `DriverManager.getConnection` in `main/`. `SqlPoolRegistry.opener` (SqlPoolRegistry.scala:26-27) and
  `SqlConnectionProbe.test` reach it. The only other `DriverManager` caller is `PipelineRunNotifyBus`, which connects to
  Helio's own DB, so it is out of scope.
- **Current TLS settings.** MySQL builds `?useSSL=false&allowPublicKeyRetrieval=true` in the URL (line 81). Postgres
  builds no `sslmode` (line 79). The design's description of today's behaviour is accurate.
- **Pool fingerprint.** It hashes six fields today (SqlPoolRegistry.scala:116-118). D3/C17 is implementable as written.
- **Codecs.** The payload has 8 fields, `jsonFormat8` appears at DataSourceProtocol.scala:44 and
  DataSourceConfigCodec.scala:19, and `decodeSql` falls back to a degenerate config (DataSourceConfigCodec.scala:83-89).
  D1 fits.
- **Edit service.** `SqlEditable = Set("rowCap","query")` and `tlsMode` is not in `CreateOnly`
  (SourceConfigEditService.scala:135-137). The SQL plan sets `shaping = changed.contains("query")` (line 67), so
  `tlsMode` is tuning-only with no extra code. A `null` overlay removes the key (line 150), which decodes as `Verify`.
  This matches the spec.
- **pgjdbc hostname verification.** `MakeSSL.convert` (MakeSSL.java:60-63) runs `verifyPeerName` with
  `PGjdbcHostnameVerifier` whenever the sslmode is `verify-full`, whatever `sslfactory` is set.
- **pgjdbc trust store.** `DefaultJavaSSLFactory` uses `SSLSocketFactory.getDefault()`, which is the JVM trust store.
  The claim that `LibPQFactory` is the default when `sslfactory` is unset holds (SocketFactoryFactory.java:56-62).
- **pgjdbc against a no-TLS server.** A server answering `N` under `verify-full` raises `PSQLException("The server does
  not support SSL.", CONNECTION_REJECTED)` (ConnectionFactoryImpl.java:698-705).
- **Connector/J under `VERIFY_IDENTITY`.**
  - It verifies the certificate.
  - `fallbackToSystemTrustStore` defaults to true and calls `tmf.init(null)`, which is the JVM default trust store
    (ExportControlled.java:182-195 and 547-559).
  - It checks the hostname after the handshake (ExportControlled.java:218-238).
- **Connector/J under `PREFERRED`.** A server without `CLIENT_SSL` is accepted (NativeAuthenticationProvider.java:148).
  The owner's "MySQL server without TLS still connects" is real driver behaviour.
- **Connector/J under `VERIFY_IDENTITY` against a server without `CLIENT_SSL`.** It refuses with
  `UnableToConnectException` (MysqlIO.15).
- **MySQL egress factory.** `MysqlEgressSocketFactory` only overrides `createSocket(props)`, so the inherited TLS
  handshake stays intact.
- **URL-parameter override.** The `databasePattern` and the host charset check (ContentSourceEgressOps.scala:124-145)
  stop a URL parameter from overriding the TLS Properties.
- **Migration.**
  - V96 and V119 use the NO FORCE/FORCE bracket on `data_sources` (V106 does not touch `data_sources` RLS, so it is not
    a precedent, but this is harmless).
  - `source_type` is `'sql'` (V13).
  - `config` became jsonb in V33.
  - `FlywayNonSuperuserAssertions.scala` exists.
  - The latest migration is V154.
- **D6 tooling.** There is precedent for generating certificates with `keytool` at test runtime (CsvUrlFetchSpec.scala:59,
  DataSourceCreateFailureCleanupSpec.scala:123). `/usr/bin/keytool` and JDK 21 are present. Embedded-postgres (zonky)
  is on the test classpath. The fake-server test plan is deterministic and needs no external database.
- **Files and schemas exist.** `SqlTab.tsx`, `EditSourceSettingsSql.tsx`, `dataSource.ts` and the four schemas exist.
  Only `data-source` and `create-pipeline-request` declare the SQL config with `additionalProperties:false`. The
  `pipeline-proposal` schema has a prose description of the sql config at line 54, which also needs the key.
- **Create form.** `SqlTab.buildConfig()` feeds infer, test and create alike (SqlTab.tsx:52-77). If the TLS control
  feeds `buildConfig`, all three honour it.

**Claims that do not hold** (Change Requests 1-4 below)
- **Hostname mismatch is not an `SSLException` in either driver.**
  - pgjdbc: `verifyPeerName` raises `new PSQLException(GT.tr("The hostname {0} could not be verified..."),
    PSQLState.CONNECTION_FAILURE)` with no cause (MakeSSL.java:92-95). That SQLState is shared with ordinary network
    failures, and the text is localizable through `GT.tr`.
  - Connector/J: the mismatch is `new IOException(CertificateException)` (ExportControlled.java:234-237). It is then
    wrapped as a CommunicationsException, with no `SSLException` in the chain.
- **A source-read `Left` never reaches a run's `errorLog`.**
  - In the run path a SQL `Left(err)` becomes `IllegalArgumentException(err)` (EngineSourceLoadOps.scala:124).
  - The run's `errorLog` is the curated text only for a `StepExecutionException` or `SourceReadLimitException`. Anything
    else is "Pipeline execution failed" (PipelineRunTerminalWrites.scala:105-109).
  - A dry run ends in the generic 422 (PipelineRunSupport.scala:46).
  - The sample, preview and refresh routes answer `502 BadGateway(msg)` (SourceReadRefusal.scala:20-21).
- **MCP lean listing.** `list_data_sources` with `lean: true` is pinned to exactly `{id,name,tag,type}`
  (helio-mcp/src/readBounds.paging.test.ts:147-152). The tool already omits `pagingWarning` in lean mode
  (tools/readLists.ts:40). `get_workspace_context` also lists sources (contextBuild.ts:172,284).

### Verdict: REFUTE

### Change Requests

1. **D4 and D6: name a classification for a hostname mismatch in both drivers, and test the MySQL case.**
   - D4's three triggers are an `SSLException` in the cause chain, pgjdbc "does not support SSL", and Connector/J
     "doesn't support SSL". None of them matches a hostname mismatch.
     - Postgres: the mismatch is a cause-less `PSQLException(CONNECTION_FAILURE)` with localizable text
       (MakeSSL.java:92-95).
     - MySQL: it is `IOException(CertificateException)` (ExportControlled.java:234-237).
   - D4 also forbids string matching. So as written, the D6 Postgres mismatch test cannot pass, or the executor will
     fall back to matching driver text.
   - Revise D4 to name a typed mechanism:
     - Postgres: for example, a Helio-owned `sslhostnameverifier` class that delegates to `PGjdbcHostnameVerifier` and
       records the mismatch in a typed way.
     - MySQL: a `java.security.cert.CertificateException` in the cause chain.
   - Also state how the MySQL no-`CLIENT_SSL` `UnableToConnectException` (MysqlIO.15) is told apart from the other
     `UnableToConnectException`s at NativeAuthenticationProvider.java:150-156 without matching its message.
   - Add a MySQL host-mismatch case to D6, spec `sql-connection-tls` and task 1.2. It needs a test-only MySQL trust seam,
     for example a test-only `trustCertificateKeyStoreUrl`. Today only Postgres mismatch is proved, so MySQL mismatch
     would surface as the generic "SQL execution failed" with no test.

2. **D4: classify a failure as a TLS refusal only when `tlsMode` is `verify`.**
   - Under `insecure`, an `SSLException` can still occur:
     - pgjdbc `prefer` rethrows the original SSL failure when the plaintext fallback also fails
       (ConnectionFactoryImpl.java:141-155).
     - Connector/J `PREFERRED` fails on a server offering broken TLS.
   - As designed, both would show a message telling the owner to set the mode to "insecure" when it already is.
   - State that classification requires `Verify`, and that a failure under `Insecure` keeps today's generic message. Add a
     unit case for this.

3. **D4, the spec "A TLS failure names the opt-out", and task 2.4: name the carrier and the status on each surface.**
   - "The run path names the source as it does for the other curated SQL messages" has no mechanism behind it. Today a
     SQL `Left` in a run or dry run is genericized:
     - The run path wraps it as `IllegalArgumentException` (EngineSourceLoadOps.scala:124).
     - The run's `errorLog` becomes "Pipeline execution failed" (PipelineRunTerminalWrites.scala:105-109).
     - The dry run becomes the generic 422 (PipelineRunSupport.scala:46).
   - So the spec's run and dry-run scenarios cannot be met without new routing.
   - State which typed carrier `fetchPooled`/`fetch` use. Options include a new typed exception that
     `PipelineRunTerminalWrites`, `executionFailureError` and `SourceReadRefusal` recognize, or reusing
     `SourceReadLimitException`. The latter brings in `SourceReadLimits.isLimitError`'s prefix match.
   - State the HTTP status a TLS refusal answers on sample, source preview, refresh, infer, dry run and step/Output
     preview: 422 (a config refusal under HEL-1964's one-status-per-class rule) or the existing 502. Add one route-level
     test that pins it.

4. **D5 and spec "MCP output warns": state which listing outputs carry the warning.**
   - `list_data_sources` in lean mode is pinned to four keys (readBounds.paging.test.ts:147-152) and already drops
     `pagingWarning` (readLists.ts:40).
   - `get_workspace_context` also lists sources (contextBuild.ts:284).
   - The spec says every `insecure` source shows the warning in MCP output that lists it, which includes lean mode.
   - Decide and write down:
     - whether lean mode carries the warning (then the four-key test changes);
     - whether `get_workspace_context` carries it;
     - the exact field name or line format.

### Non-blocking notes
- **Task 3.1 leaves a decision to the executor** ("only when off, or always"). Decide it here. Sending always is simpler,
  and since `buildConfig` feeds infer, test and create, say explicitly that all three carry it.
- **The D6 Postgres trust seam has a clean answer already.** pgjdbc instantiates `sslfactory` by class name. A
  Helio-owned `WrappedFactory` subclass (production default: `SSLSocketFactory.getDefault()`) with a test-only override
  is that seam, so the "escalate if no clean seam" branch should not be needed. Keep any test hook out of shared mutable
  global state that a parallel spec could observe.
- **The curated message is wrong for a server with no TLS.** It says "certificate could not be verified" when the server
  offers no TLS at all. Consider wording that covers both cases. Not blocking, because the spec pins only the semantics.
- **Migration literal.** Prefer `'"insecure"'::jsonb` in `jsonb_set` for readability. The untyped literal resolves
  correctly either way.
- **Line budget.** `SqlConnectorDriver.scala` is 377 lines. New `failureMessage` and `SqlConnectionProbe` cases plus
  classification could approach 400. Classification belongs in `SqlTls.scala`, as D2 intends.
