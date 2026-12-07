## Context

Every user SQL connection goes through one chokepoint, `SqlConnectorDriver.connect` (main 32b6a5dfc):
`DriverManager.getConnection(buildJdbcUrl(config), connectionProperties(config, caps))`, wrapped in the egress guard.
Pooled reads (`SqlPoolRegistry` default opener, `SqlPooledAccess`, `SqlRowReader`) and the direct callers (refresh,
preview, infer, create envelope, `testConnection`, assistant `test_connection`) all reach it. Today:

- Postgres: `jdbc:postgresql://h:p/db`, no `sslmode` → pgjdbc default `prefer` (encrypt if offered, no verification).
- MySQL: `...?useSSL=false&allowPublicKeyRetrieval=true` → always plaintext, and public-key retrieval lets an impostor
  ask for the password encrypted to its own key.

SQL sources have no Connector row; `SqlSourceConfig` (dialect, host, port, database, user, password, query, rowCap) is
stored as `data_sources.config` (jsonb). Driver versions: pgjdbc 42.7.13, mysql-connector-j 8.3.0. The MySQL socket
factory extends `StandardSocketFactory` (TLS handshake supported); the Postgres one is a plain `javax.net.SocketFactory`
that pgjdbc wraps with its SSL factory after the egress-checked connect.

`SqlConnectorDriver.scala` is 377 lines: new logic goes in a new file so it stays under ~400.

Owner rulings (2026-12-07, recorded in events.jsonl `escalation.answered`): (1) grandfather-flagged; (2)
owner-only-everywhere, `insecure` = encrypt-if-offered without verification, prove a MySQL server without TLS still
connects; (3) JVM default trust store only, per-source CA is a follow-up.

## Goals / Non-Goals

Goals: verified TLS by default for new SQL sources; a per-source owner-only opt-out with warnings in UI and MCP; a
curated failure message naming the opt-out; existing sources grandfathered as `insecure` by migration.

Non-goals: per-source CA certificate (follow-up); HEL-2000's rows-pool claim for direct callers; any edit to
`SourceRowsPool`/`SqlRowReader` accounting, `AssistantToolExecutor.scala`, `AssistantSystemPrompt.scala` (HEL-1862), or
`scripts/check-migration-versions.mjs` (HEL-1996); Helio's own `DATABASE_URL`.

## Decisions

### D1 `tlsMode` lives on `SqlSourceConfig` as an ADT

Add `tlsMode: SqlTlsMode = SqlTlsMode.Verify` (sealed trait `Verify | Insecure`, wire values `"verify"`/`"insecure"`) to
`SqlSourceConfig`, and `tlsMode: Option[JsValue]` to `SqlSourceConfigPayload` (raw, validated in `toDomainChecked` like
`rowCap`: absent/`null` → `Verify`; `"verify"`/`"insecure"` → that; anything else → `400` "tlsMode must be \"verify\" or
\"insecure\""). Stored-config decode reads the same key type-only and treats an unknown stored value as `Verify`
(fail closed). `fromDomain` writes `tlsMode` explicitly so a PATCH round-trip and the list response carry it. Both codecs
grow from `jsonFormat8` to `jsonFormat9`: the stored-config one (DataSourceConfigCodec.scala:19) and the wire one
(DataSourceProtocol.scala:44). Alternative considered: a boolean `verifyTls` — rejected, the owner
ruling names `tlsMode verify|insecure`, and a string leaves room for a later CA-backed mode.

### D2 One helper owns the URL/property mapping (`SqlTls.scala`)

A new `domain/connectors/SqlTls.scala` maps `(dialect, tlsMode)` to the JDBC URL query and driver Properties.
`buildJdbcUrl`/`connectionProperties` call it; no TLS literal appears anywhere else.

- Postgres `Verify`: `sslmode=verify-full`, `sslfactory=<Helio SqlTlsPgSslFactory>` and
  `sslhostnameverifier=<Helio SqlTlsPgHostnameVerifier>` (Properties, never URL). Reason: pgjdbc's default `LibPQFactory`
  reads `~/.postgresql/root.crt`, not the JVM trust store. `SqlTlsPgSslFactory` extends pgjdbc's `WrappedFactory`; with
  no `sslfactoryarg` it wraps `SSLSocketFactory.getDefault()` (the JVM trust store, exactly `DefaultJavaSSLFactory`'s
  behaviour); with an `sslfactoryarg` (test-only, D6) it loads that PKCS12 trust store. `SqlTlsPgHostnameVerifier`
  delegates to `PGjdbcHostnameVerifier.INSTANCE` and, when that returns false, throws the typed
  `SqlTlsHostMismatchException` (a `RuntimeException`, value-free) instead of returning false, so the mismatch is
  typed in the cause chain (pgjdbc's own mismatch error is a cause-less `CONNECTION_FAILURE` with localizable text,
  MakeSSL.java:92-95). The executor probes that the thrown exception survives in the cause chain `connect` sees; if
  pgjdbc swallows it, escalate rather than match text.
- Test-only trust seam (no global state): `connect` gains a `private[connectors]` `testTrustStore: Option[TestTrust] =
  None` (path + store password) threaded to `SqlTls`; production callers never pass it and no config key reaches it.
  Postgres maps it to `sslfactoryarg` (the path; the password travels as a second Helio-owned property the factory reads);
  MySQL to `trustCertificateKeyStoreUrl=file:...`, `trustCertificateKeyStoreType=PKCS12`,
  `trustCertificateKeyStorePassword`, `fallbackToSystemTrustStore=false`.
- Class shapes: `SqlTlsPgSslFactory` and `SqlTlsPgHostnameVerifier` are top-level `final class`es with public
  constructors, registered as `classOf[..].getName`. pgjdbc tries a `(Properties)` constructor first, then
  `(String sslfactoryarg)`, then no-arg; the factory takes `(Properties)` and reads `sslfactoryarg` (and the password
  property) from it, so the precedence cannot drop the argument.
- Postgres `Insecure`: `sslmode=prefer` (explicit, today's behaviour).
- MySQL `Verify`: `sslMode=VERIFY_IDENTITY`, no `allowPublicKeyRetrieval`, `fallbackToSystemTrustStore=true` (the
  8.3.0 default, set explicitly), no `trustCertificateKeyStoreUrl`.
- MySQL `Insecure`: `sslMode=PREFERRED`, keep `allowPublicKeyRetrieval=true` only here (an `insecure` source already
  accepts an unverified server; dropping it would break `caching_sha2_password` logins over plaintext for grandfathered
  sources).
- All TLS keys go in `Properties`. The URL keeps only the host/port/database it builds today (MySQL loses its query
  string). `validateConfigShape`'s database pattern already stops a URL parameter from overriding a Property; keep it.

### D3 Pool fingerprint includes `tlsMode` (standing constraint C17)

`SqlPoolRegistry.fingerprint` hashes `tlsMode`'s wire value along with the existing six fields, so an edit replaces
(closes) the old pool, exactly like a credential change.

### D4 A curated TLS failure message

**Classification (in `SqlTls`, keeping `SqlConnectorDriver.scala` under ~400 lines).** `connect` maps a driver failure
to the typed `SqlTlsRefusedException` **only when `tlsMode` is `Verify`** (skeptic CR2: under `Insecure`, pgjdbc
`prefer` can rethrow an SSL failure and Connector/J `PREFERRED` fails on broken TLS; those keep today's generic message,
since telling an `insecure` owner to choose `insecure` is wrong). Under `Verify`, a failure is TLS when its cause chain
(bounded walk, as `refusalInCauseChain` does) holds any of:

1. `javax.net.ssl.SSLException` (any subclass): untrusted certificate, handshake failure, both drivers.
2. `SqlTlsHostMismatchException`: Postgres hostname mismatch (thrown by `SqlTlsPgHostnameVerifier`, D2).
3. `java.security.cert.CertificateException`: MySQL hostname mismatch (Connector/J wraps it as
   `IOException(CertificateException)`, ExportControlled.java:234-237).
4. Postgres server answered `N` to SSLRequest: a `PSQLException` whose SQLState is `CONNECTION_REJECTED` and whose
   message equals `org.postgresql.util.GT.tr("The server does not support SSL.")`, the driver's own localizer evaluated
   at runtime (not a Helio literal, so it tracks the driver's locale).
5. MySQL server without `CLIENT_SSL`: a `com.mysql.cj.exceptions.UnableToConnectException` (or its JDBC wrapper's
   cause) whose message equals `com.mysql.cj.Messages.getString("MysqlIO.15")`, the driver's own resource bundle
   evaluated at runtime, which tells it apart from the other `UnableToConnectException`s
   (NativeAuthenticationProvider.java:150-156) without a Helio literal.

Never match a host, user or Helio-written string. Each trigger has its own red test (D6); if a probe shows a trigger
reaches `connect` in another shape, the executor records the probe and adjusts that one trigger, never widening to a
text match.

**Message (value-free, covers no-TLS as well as a bad certificate):** `SqlTls.RefusedMessage` =
`The database server did not pass TLS verification (it offered no TLS, or its certificate is untrusted or for another
host). If it has no publicly trusted certificate for its host, set the source's tlsMode to "insecure" (encrypts when
offered, never verified).` (literal key `tlsMode`, so API and MCP callers can act on it; tests assert the exact text.)

Accepted trade-off: under `verify`, trigger 1 reports any `SSLException`, including a transient reset mid-handshake, as
a verification failure (`422`). Rare, and the message stays accurate in what it asks the owner to check.

**Carrier and statuses (skeptic CR3 round 1, CR1 round 2).** HEL-1964: a config refusal is one class, `422`. Two
families of surface, two pieces, both required (not alternatives):

- **Engine surfaces (run, dry run, step/Output preview, sample route).** The SQL branch of `EngineSourceLoadOps`
  (line ~124) wraps every `Left` as `IllegalArgumentException` and never consults `isLimitError`, so a bare
  `Left(message)` would become "Pipeline execution failed", the generic dry-run 422 and a `502` sample. Therefore
  `SqlConnectorDriver.fetchPooled` (and `fetch`, the unpooled engine read, if it exists separately) handles a
  `SqlTlsRefusedException` exactly like its existing `SqlReadLimitException` arm (SqlConnectorDriver.scala ~315):
  `Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(source.name, SqlTls.RefusedMessage)))`, busy
  false. `PipelineRunTerminalWrites`, the dry-run/preview error path and `SourceSampleService` already map
  `SourceReadLimitException` to the source-named `errorLog` and `422`.
- **Connector-failure surfaces (refresh, source preview, infer, analyze-proposal).** These take the `Left` string
  through `SourceReadRefusal.connectorFailure`, so `execute`, `testConnection` and every `.left.map` that special-cases
  `SqlEgressRefusedException` also special-case `SqlTlsRefusedException`, returning `Left(SqlTls.RefusedMessage)`
  verbatim, and `SourceReadLimits.isLimitError` gains exactly `e == SqlTls.RefusedMessage` (equality, not a prefix;
  `isBusyError` false). That equality also makes `forSource` name the source.
- The executor's route/run tests (D6) are what prove each surface; a surface the tests show still answering `502` or a
  generic message is a defect, not a documentation gap.
- Create's `fetchError`, a config PATCH's `fetchError` and the connection test's `error` carry the message verbatim in
  their existing shapes.
- One route-level spec pins `422` + the message on the sample route and on a dry run, and one run spec pins the
  source-named `errorLog`.

Never log certificate contents or driver text alongside credentials.

### D5 Owner-only, warning surfaces, edit path

- `SourceConfigEditService.SqlEditable` becomes `Set("rowCap", "query", "tlsMode")`; `tlsMode` is tuning-only (no
  re-infer, no connection). Grantees are already `404` on config PATCH; no new authorization code.
- `POST /api/sources`, inline pipeline roots, proposal/assistant-authored roots share `SqlSourceConfigPayload`, so they
  accept `tlsMode` with no per-path code. Schemas: `data-source.schema.json`, `create-pipeline-request.schema.json`,
  `pipeline-proposal.schema.json`, `patch-data-source-request.schema.json` gain the optional enum.
- Detail panel (skeptic round 2 CR3): `SourceDetailPanel` shows the warning for an `insecure` SQL source whenever the
  source is shown, with the Edit-settings form closed, using the same pattern and tokens as the REST `pagingWarning`
  (SourceDetailPanel.tsx ~257-264). It also stays inside the settings form. Jest asserts it renders with the form
  closed and is absent for a `verify` source. A source-list badge is out of scope (a possible follow-up).
- `pipeline-proposal.schema.json` describes the SQL config in prose (around line 54): add `tlsMode` there too.
- Frontend: `SqlTab` (create) gets a "Verify TLS certificate (recommended)" control, on by default; turning it off shows
  the warning. `SqlTab.buildConfig()` ALWAYS includes `tlsMode` (`"verify"` or `"insecure"`), so infer, the connection
  test and create all honour the control (they share `buildConfig`). `EditSourceSettingsSql` shows the control prefilled
  (absent → verify) and the warning while `insecure`, sending only `{tlsMode}` when that is the only change, with no
  re-read confirmation. Types in `dataSource.ts`. DESIGN.md tokens/components apply.
- helio-mcp (skeptic CR4): `create_sql_data_source` input accepts `tlsMode` (enum, optional, default verify, described
  in the tool text) and its result carries `tlsWarning: "<warning text>"` when the created source is `insecure`. The
  full (non-lean) `list_data_sources` item for an `insecure` SQL source carries the same `tlsWarning` field. Lean
  `list_data_sources` stays pinned to `{id, name, tag, type}` and `get_workspace_context` is unchanged — the same rule
  the existing `pagingWarning` follows (readLists.ts:40); both are summaries that point the agent to the full listing.
  The spec states this scope. `update_data_source` (helio-mcp's wrapper of the config PATCH, skeptic round 2 CR2)
  accepts `tlsMode` (enum) in its strict SQL config schema, lists it in its description, no longer calls it create-only,
  and carries `tlsWarning` on its result when the updated source is `insecure`. `create_pipeline`'s inline SQL root
  forwards `tlsMode` to `createSqlDataSource` instead of dropping it, and its result carries `tlsWarning` (naming the
  root) when an inline SQL root is `insecure`; `add_root` shares the same inline-source resolver, so its result carries `tlsWarning`
  the same way (cycle 2 scope record: dropping it there would silently hide the opt-out), pinned by a test and named in its tool
  description. Each has a test. One warning constant per codebase (frontend, MCP) plus a seam fixture under
  `shared-test-fixtures/sql-tls/` that both tests read, so the two strings cannot drift.

### D6 Deterministic tests without a real external database (standing constraint C15)

- Certificates: generated at test runtime with the JDK `keytool` (PKCS12, self-signed, CN for a wrong host and for
  `localhost`), under the test's temp dir; no private key is committed or printed.
- Postgres verify refusal: a minimal in-test fake server (accepts the 8-byte SSLRequest, answers `S`, then serves TLS
  from an `SSLServerSocket` with the self-signed key) — `verify` must fail with `SqlTlsRefusedException` and the fake must
  record that no StartupMessage carrying the user arrived. Also a fake answering `N` (no TLS) → refused under `verify`.
  Mismatch: the same fake, with its certificate trusted through the test-only `testTrustStore` seam (D2) and a CN for
  another host → refused with `SqlTlsRefusedException` via `SqlTlsHostMismatchException`. Positive control: the same
  trusted certificate with CN `localhost` gets past TLS (proves the mismatch test fails for the hostname reason, not the
  trust reason). No global `javax.net.ssl.*` property is set by any test.
- Postgres opt-out: embedded-postgres (existing zonky harness, no TLS) connects under `insecure`; the self-signed fake
  completes the TLS handshake under `insecure` (the fake then closes; assert the client proceeded past TLS).
- MySQL: a fake server that sends a protocol-10 handshake greeting advertising `CLIENT_PROTOCOL_41`,
  `CLIENT_SECURE_CONNECTION` and `CLIENT_PLUGIN_AUTH` (else Connector/J fails on another `UnableToConnectException`),
  with or without the `CLIENT_SSL` capability.
  `verify` + self-signed TLS → refused, no HandshakeResponse with credentials received; `verify` + trusted (via
  `testTrustStore`) certificate for another host → refused (hostname); `verify` + trusted `localhost` certificate → TLS
  completes (positive control); `verify` + no `CLIENT_SSL` → refused; `insecure` + no `CLIENT_SSL` → the fake receives a
  plaintext HandshakeResponse (proves the owner's "MySQL server without TLS still connects" at the protocol boundary);
  `insecure` + self-signed → TLS handshake completes.
- Every refusal asserts `SqlTlsRefusedException` / the exact `SqlTls.RefusedMessage`. One case per mode: an
  `insecure` source whose fake breaks the TLS handshake gets today's generic message, not the TLS message (CR2).
- Route/run level: sample route and dry run answer `422` with the message; a run's `errorLog` is
  `Source "<name>": <message>` (CR3).
- **Existing SQL test suite (skeptic round 3 CR1).** The new default refuses the non-TLS zonky embedded Postgres, so
  every existing spec that builds a SQL config without `tlsMode` and connects will go red. Plan, done in one
  reviewable step and called out in the PR:
  - (a) The edit set is defined by an observed red, not a grep (skeptic round 4 CR1):
    - (i) Red run, the WHOLE backend suite (skeptic round 5 CR1): after the `Verify` default and the `SqlTls`
      mapping land, and BEFORE any existing spec is edited, run from `backend/`, for each `I` in `0..7`:
      `HELIO_TEST_SHARD_INDEX=I HELIO_TEST_SHARD_COUNT=8 nice -n 19 sbt -J-Xmx3g testFull` (the HEL-1287 sharding in
      `build.sbt`; 8 legs instead of CI's 4 so each finishes under the 600 s tool timeout per C5; a leg that does not
      is re-run as two legs of `COUNT=16`, recorded). Foreground only. Raw output of every leg saved as `.txt`
      evidence. The evaluator re-runs exactly these commands.
    - (ii) Causal attribution (skeptic round 5 CR2): a control run of exactly the red set's specs with ONLY the
      default temporarily flipped to `Insecure` (an uncommitted one-line probe in `SqlSourceConfig`'s default, its
      diff recorded in the evidence, reverted immediately after) must be all green. A spec joins the edit set only if
      it is red under the `Verify` default (i) AND green under the `Insecure` probe (ii). Red in both is a defect to
      investigate, never a fixture to edit. Both runs recorded as `.txt`. `tls-fixture-files.txt` lists each admitted
      spec with its red failure message.
    - (iii) Exactly two edit shapes are allowed: the shared helper call for a Scala `SqlSourceConfig` or
      `SqlSourceConfigPayload` builder (one helper object, `backend/src/test/scala/com/helio/testsupport/
      SqlTestTls.scala` (or the nearest existing test-support package), with an overload per type), or adding
      `"tlsMode":"insecure"` to a JSON SQL config literal. `tls-fixture-files.txt` maps each admitted spec to the ONE
      file edited for it: the spec itself, or the `*Support.scala` / shared builder it mixes in, edited once at its
      builder (skeptic round 5 CR3).
    - Accepted: a support-file edit turns on `insecure` for every spec mixing it in, including non-red ones. Those
      specs connect to the non-TLS embedded Postgres, so `insecure` matches what they always did; per-call-site edits
      are not required.
    - (iv) The evaluator checks that the edited existing backend test files equal the set of mapped edit targets plus
      `SqlTestTls.scala`, and that every hunk in them is one of the two shapes.
    - Specs that stay green under `Verify` while no longer really connecting (e.g. `RowCapCreateAndSampleSpec`, whose
      create returns `fetchError` and asserts only `rowCap` storage) are left unedited and named in the PR body, so
      "all green" is not read as "all still connect".
    - (v) After the edits the same shards are re-run; every file in the red set is green, recorded as `.txt`.
    - Frontend and helio-mcp tests that assert on request bodies (`buildConfig()` now always carries `tlsMode`; e.g.
      `SqlTab.test.tsx`, `TestConnectionAffordance.test.tsx`, `dataSourceService.test.ts`, `updateDataSource.test.ts`,
      `rowCapSeam.test.ts`) are legitimate contract changes under the same rule: their hunks only add `tlsMode`.
    - `tlsMode` is the LAST field of `SqlSourceConfigPayload` and `SqlSourceConfig` (after `rowCap`), with a default,
      so the ~26 positional test call sites keep compiling and keep their meaning.
  - (b) `SqlConnectorDriverSpec`'s URL assertion (`useSSL=false`, `allowPublicKeyRetrieval=true`, ~:73-76) is rewritten
    against the `SqlTls` mapping for both modes, not deleted.
  - (c) `SqlConnectorTlsSpec` (a real self-signed TLS embedded Postgres, `openssl`-minted, cancels without openssl):
    the "driver default prefer" case becomes an explicit `Insecure` case (still TLS); a new `Verify` case against the
    same server is refused with `SqlTlsRefusedException`; with `testTrustStore` and a `localhost` certificate a `Verify`
    positive control runs a real query end to end; the `sslmode=require` cases build Properties for `Insecure` (no
    verifying factory) and keep their meaning. The keytool-based fakes stay the always-on proof.
  - Seam fixtures holding SQL config shapes (`shared-test-fixtures/source-config-edit/`, `row-cap/`) gain `tlsMode`
    because `fromDomain` writes it; that is a contract change, regenerated through their existing seam specs.
- Unit: `SqlTls` mapping table per (dialect, mode, testTrustStore); payload validation (absent/null/verify/insecure/bad
  value/bad type); fingerprint differs by mode; edit service treats `tlsMode` as editable and tuning-only.
- Red first (C12): commit the failing run of the refusal and mapping specs as `.txt` before implementation; mutation:
  revert `SqlTls` Postgres verify to `prefer` and MySQL to `useSSL=false` and show the refusal specs go red.

### D7 Grandfathering migration

`V<next>__sql_sources_tls_mode_grandfather.sql` (version taken from `origin/main` right before the final gate and
re-checked immediately before the auditor merges — HEL-1991 lesson):

```sql
ALTER TABLE data_sources NO FORCE ROW LEVEL SECURITY;
UPDATE data_sources SET config = jsonb_set(config, '{tlsMode}', '"insecure"'::jsonb)
 WHERE source_type = 'sql' AND NOT (config ? 'tlsMode');
ALTER TABLE data_sources FORCE ROW LEVEL SECURITY;
```

The NO FORCE/FORCE bracket follows V96/V119: Flyway runs as the non-BYPASSRLS table owner, and under FORCE the
UPDATE would silently touch zero rows. A migration spec proves it updates rows as a non-superuser role using the
existing `FlywayNonSuperuserAssertions` harness (a superuser-only test would pass vacuously — see MISTAKES.md / the
v0.7.x RLS incident). Verify the exact `source_type` value and that `config` is a jsonb object for SQL rows by reading
the repository and a dev row, not this document.

Residual (accepted, stated): during a rolling deploy an old instance could create a SQL source after the migration ran;
that row has no `tlsMode` and the new code reads it as `verify`. Prod runs at most 2 instances with a short overlap;
the owner can switch it on the settings page. Likewise an old instance serving a config PATCH in that window
re-serialises the config without `tlsMode`, so an edited grandfathered source would become `verify`. Same short window,
same remedy. Not mitigated further.

## Risks / Trade-offs

- RDS/Cloud SQL/Supabase/self-signed users must opt out for NEW sources until the CA follow-up. Mitigated by the curated
  message naming the opt-out.
- MySQL grandfathered sources move from plaintext to opportunistic TLS; a server offering broken TLS could now fail.
  Accepted by the owner; proved for the no-TLS server case.
- `DefaultJavaSSLFactory` hostname verification must be proven (D6) — the one place a silent no-verify could hide.

## Gate-Chain Implications Checklist

Not applicable: the change touches no `.husky/**` file and no script the pre-commit hook invokes.
