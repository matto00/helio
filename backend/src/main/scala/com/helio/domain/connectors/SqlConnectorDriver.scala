package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaInferenceEngine, SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.{InferredSchema, SqlSource, SqlSourceConfig}
import com.helio.services.sources.{ContentSourceSupport, EgressCheck}
import spray.json._

import java.net.InetAddress
import java.sql.{Connection, DriverManager, Types}
import java.util.Properties
import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.Try
import scala.collection.mutable

object SqlConnectorDriver extends ConnectorDriver[SqlSourceConfig] {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "sql",
    displayName = "SQL Database",
    supportsIncremental = false,
    authKind = "basic",
    transport = ConnectorTransport.Sql,
    billedPerRead = false,
    // Matches SqlSourceConfigPayload's fields (DataSourceProtocol.scala) — all
    // seven are required on that payload; `password` is the one secret field.
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "dialect", label = "Dialect", secret = false),
      ConnectorFieldDescriptor(name = "host", label = "Host", secret = false),
      ConnectorFieldDescriptor(name = "port", label = "Port", secret = false),
      ConnectorFieldDescriptor(name = "database", label = "Database", secret = false),
      ConnectorFieldDescriptor(name = "user", label = "User", secret = false),
      ConnectorFieldDescriptor(name = "password", label = "Password", secret = true),
      ConnectorFieldDescriptor(name = "query", label = "Query", secret = false)
    )
  )


  val supportedDialects: Vector[String] = Vector("postgresql", "mysql")

  /** `matches` is a whole-string match, so a trailing newline or any `?&;/#%=` / whitespace fails. */
  private val databasePattern = "[A-Za-z0-9_.$-]+"

  /** HEL-998: the single shape validator every path that accepts a SQL config calls (create,
   *  infer, test-connection, inline pipeline sources) and `connect` re-applies. The dialect must
   *  be one with a connect-time socket-factory hook, and the database name is interpolated into
   *  the JDBC URL where query parameters outrank Properties, so it must not be able to carry
   *  `?socketFactory=...`. */
  def validateConfigShape(config: SqlSourceConfig): Either[String, Unit] =
    if (!supportedDialects.contains(config.dialect))
      Left(s"Unsupported SQL dialect '${config.dialect}': supported dialects are ${supportedDialects.mkString(", ")}")
    else if (!config.database.matches(databasePattern))
      Left("Invalid database name: only letters, digits, '_', '.', '$' and '-' are allowed")
    else Right(())

  def buildJdbcUrl(config: SqlSourceConfig): String = config.dialect match {
    case "postgresql" =>
      s"jdbc:postgresql://${config.host}:${config.port}/${config.database}"
    case "mysql" =>
      s"jdbc:mysql://${config.host}:${config.port}/${config.database}"
    case other =>
      throw SqlConfigRefusedException(s"Unsupported SQL dialect '$other': supported dialects are ${supportedDialects.mkString(", ")}")
  }

  /** Driver Properties (never URL text) attaching the connect-time hook. `loginTimeout=0` pins
   *  pgjdbc to connect on the calling thread: a non-zero value moves the connect onto a driver
   *  thread where the [[EgressConnectGuard]] thread-locals are unset, so the factory would have no
   *  pinned target and (HEL-2088) refuse every connect, fail closed. */
  private[connectors] def connectionProperties(
      config: SqlSourceConfig,
      caps: SqlReadCaps = SqlReadCaps.default,
      testTrustStore: Option[SqlTls.TestTrust] = None
  ): Properties = {
    val props = new Properties()
    // HEL-1864: every TLS key, from the one mapping; set first so none of the keys below can be shadowed by it.
    SqlTls.properties(config.dialect, config.tlsMode, testTrustStore).foreach { case (k, v) => props.setProperty(k, v) }
    props.setProperty("user", config.user)
    props.setProperty("password", config.password)
    config.dialect match {
      case "postgresql" =>
        props.setProperty("socketFactory", classOf[PgEgressSocketFactory].getName)
        props.setProperty("loginTimeout", "0")
        // HEL-2256: one login method, which has never worked for a SQL source, is not started. Every other method is as before.
        props.setProperty("requireAuth", "!sspi")
        // HEL-2346: the batch limit is checked by PgAnswerStream alone, so pgjdbc's own `maxResultBuffer` is not set.
        props.setProperty("gssEncMode", "disable")
        props.setProperty("binaryTransferDisable", PgColumnTypes.BinaryArrays)
        props.setProperty("preparedStatementCacheQueries", "0")
      case _ =>
        props.setProperty("socketFactory", classOf[MysqlEgressSocketFactory].getName)
        // The largest packet the client accepts, below 16 MiB - 1 so every oversized row is refused packet by packet (design D3).
        props.setProperty("maxAllowedPacket", caps.maxRowBytes.toString)
        // HEL-2256: the two login steps that do not wait on the socket, under the connection deadline.
        props.setProperty("authenticationPlugins", s"${classOf[SqlLdapSaslPlugin].getName},${classOf[SqlKerberosPlugin].getName}")
    }
    props
  }

  /** HEL-952 design.md Decision 1/2: validates `config.host` — the EXACT string [[buildJdbcUrl]]
   *  interpolates into the JDBC URL — via the shared `ContentSourceSupport.checkEgressHost` policy
   *  core (no policy duplicated). `failOnUnresolvable` distinguishes the two dispositions design.md
   *  Decisions 2/3 require for the SAME "does not resolve right now" outcome: connect time
   *  (Decision 2, the security boundary) fails closed on it — an unresolvable host can never be
   *  connected to, so there is nothing to preserve; create time (Decision 3) tolerates it — a
   *  source naming a not-yet-provisioned host, or hitting a transient DNS blip, must still be
   *  creatable, and the connect-time check re-validates on every actual use anyway so nothing
   *  escapes. `Disallowed`/`Invalid` are ALWAYS fatal, at either time. */
  def checkConfigEgress(
      config: SqlSourceConfig,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      failOnUnresolvable: Boolean = true
  ): Either[String, Unit] =
    ContentSourceSupport.checkEgressHost(config.host, resolveHost, isBlocked) match {
      case EgressCheck.Allowed(_)                            => Right(())
      case EgressCheck.Unresolvable(_) if !failOnUnresolvable => Right(())
      case EgressCheck.Unresolvable(msg)                     => Left(s"Egress refused: $msg")
      case EgressCheck.Invalid(msg)                          => Left(s"Egress refused: $msg")
      case EgressCheck.Disallowed(msg)                       => Left(s"Egress refused: $msg")
    }

  /** HEL-2088: the connect-time form of [[checkConfigEgress]] (an unresolvable host is a refusal): the same single resolution through
   *  the injected `resolveHost`, returning EVERY address it validated, in the resolver's order, so `connect` can pin the driver's
   *  TCP connect to them. */
  private def resolveConfigEgress(
      config: SqlSourceConfig,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean
  ): Either[String, Vector[InetAddress]] =
    ContentSourceSupport.checkEgressHost(config.host, resolveHost, isBlocked) match {
      case allowed: EgressCheck.Allowed => Right(allowed.validated)
      case EgressCheck.Unresolvable(msg) => Left(s"Egress refused: $msg")
      case EgressCheck.Invalid(msg)      => Left(s"Egress refused: $msg")
      case EgressCheck.Disallowed(msg)   => Left(s"Egress refused: $msg")
    }

  /** Opens a JDBC connection for the given config. Throws [[SqlConfigRefusedException]] for a
   *  config [[validateConfigShape]] refuses, [[SqlEgressRefusedException]] if `checkConfigEgress`
   *  refuses the host (HEL-952 design.md Decision 2 — every SQL operation reaches this one
   *  chokepoint) or the driver's own connect-time hook refuses the address it is about to connect
   *  to, or a driver exception on any other connection failure.
   *
   *  HEL-2088: the host is resolved ONCE, through the injected `resolveHost`; the driver's socket factory is pinned to the addresses
   *  that resolution returned (see [[EgressConnectGuard]], `PgEgressSocketFactory`, `MysqlEgressSocketFactory`), so no driver-side
   *  lookup decides the destination and a DNS rebind after the check cannot reach an internal address (HEL-998 still re-validates
   *  each pinned address at connect). `connectIsBlocked` defaults to the same `isBlocked` seam
   *  (keyed by `config.host`) so production uses the real denylist and tests that admit a known
   *  host through the guard admit it at connect too; pass it explicitly to make only the
   *  connect-time hook stricter or looser than the guard.
   *
   *  HEL-2256: the lookup, TCP connect, TLS and login run under one [[SqlConnectDeadline]]: the one already running on this thread
   *  (a pooled borrow's), else one of `caps.connectLimit`. Past it, this throws [[SqlConnectDeadlineException]]. */
  def connect(
      config: SqlSourceConfig,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      connectIsBlocked: Option[InetAddress => Boolean] = None,
      caps: SqlReadCaps = SqlReadCaps.default,
      // HEL-1864 D2: test-only trust seam; production callers never pass it.
      testTrustStore: Option[SqlTls.TestTrust] = None,
      // Test-only seam around the driver call itself; production callers never pass it.
      getConnection: (String, Properties) => Connection = DriverManager.getConnection(_, _)
  ): Connection = {
    validateConfigShape(config).left.foreach(msg => throw SqlConfigRefusedException(msg))
    val deadline = SqlConnectDeadline.current.getOrElse(SqlConnectDeadline(caps.connectLimit))
    resolveConfigEgress(config, deadline.lookup(resolveHost), isBlocked) match {
      case Left(msg) => throw SqlEgressRefusedException(msg)
      case Right(validated) =>
        val predicate = connectIsBlocked.getOrElse((addr: InetAddress) => isBlocked(config.host, addr))
        val target    = ConnectTarget(validated, config.port, predicate, config.host, new ConnectSockets(caps.stepLimit), PgAnswerLimits.of(caps))
        // HEL-2256: a failed connect, of any kind, closes every socket made for it; a driver error leaves as an ordinary failure.
        def driverConnect =
          SqlConnectDeadline.run(deadline)(getConnection(buildJdbcUrl(config), connectionProperties(config, caps, testTrustStore)))
        try
          deadline.expiring(target.sockets) {
            val conn = target.sockets.closingOnFailure(SqlDriverCall(EgressConnectGuard.withTarget(target)(driverConnect)))(SqlDriverCall.close)
            SqlOpenConnection.register(conn, target.sockets)
            conn
          }
        catch {
          case e: Exception =>
            refusalInCauseChain(e).foreach(r => throw r)
            // Before TLS: a socket closed in a handshake can look like a TLS failure, and the certificate is not at fault.
            deadlineFailure(e, deadline).foreach(d => throw d)
            SqlTls.classify(config.tlsMode, e).foreach(r => throw r)
            throw e
        }
    }
  }

  private def causeChain(e: Throwable): Iterator[Throwable] = Iterator.iterate(e)(_.getCause).takeWhile(_ != null).take(20)

  private def refusalInCauseChain(e: Throwable): Option[SqlEgressRefusedException] =
    causeChain(e).collectFirst { case r: SqlEgressRefusedException => r }

  private def deadlineFailure(e: Throwable, deadline: SqlConnectDeadline): Option[SqlConnectDeadlineException] =
    causeChain(e).collectFirst { case d: SqlConnectDeadlineException => d }.orElse(Option.when(deadline.passed)(deadline.exceeded))

  /** Executes the query and returns rows as a sequence of column-name → JsValue maps.
   *  Uses `scala.concurrent.blocking` to avoid starving the Pekko dispatcher.
   *  The whole read (every fetch batch, not only the execute) runs under one deadline of `SourceReadLimits.SqlReadTimeoutSeconds`, and its
   *  heap under the limits of [[SqlReadCaps]]; row count is capped at `maxRows`. */
  def execute(
      config: SqlSourceConfig,
      maxRows: Int,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      caps: SqlReadCaps = SqlReadCaps.default,
      rows: RowsHold = null,
      claim: SqlRowsClaim = SqlRowsClaim.default
  )(implicit ec: ExecutionContext)
      : Future[Either[String, Seq[Map[String, JsValue]]]] =
    executeRaw(config, maxRows, resolveHost, isBlocked, caps, rows, claim).map(_.left.map(failureMessage))

  /** [[execute]] with the failure kept as the `Throwable`, so [[fetchPooled]] can tell a limit refusal from any other failure (design D5). */
  private def executeRaw(
      config: SqlSourceConfig,
      maxRows: Int,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      caps: SqlReadCaps,
      rows: RowsHold,
      claim: SqlRowsClaim
  )(implicit ec: ExecutionContext): Future[Either[Throwable, Seq[Map[String, JsValue]]]] =
    readOn(config, maxRows, caps, rows, claim)(() => connect(config, resolveHost, isBlocked, caps = caps))

  /** The unpooled read on the connection `open` makes; `private[connectors]` so a spec can hand it its own. */
  private[connectors] def readOn(config: SqlSourceConfig, maxRows: Int, caps: SqlReadCaps, rows: RowsHold, claim: SqlRowsClaim)(open: () => Connection)(
      implicit ec: ExecutionContext
  ): Future[Either[Throwable, Seq[Map[String, JsValue]]]] =
    SqlClaimedRead.runGuarded(config, maxRows, caps, rows, claim) { body =>
      val conn = open()
      try body(conn)
      finally {
        // HEL-2264: one step; the read's outcome stands.
        SqlOpenConnection.cleanup(conn) { SqlReadOnlyTxn.end(conn); SqlDriverCall.close(conn) }
        ()
      }
    }

  private def failureMessage(e: Throwable): String = SqlFailureMessage(e)

  /** HEL-534: as [[execute]] for a SAVED source, on a connection from the source's pool (postgresql only; any other dialect
   *  runs the unpooled path unchanged). See [[SqlPooledAccess]]. */
  def executePooled(
      source: SqlSource,
      maxRows: Int,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      registry: SqlPoolRegistry = SqlPoolRegistry.default,
      caps: SqlReadCaps = SqlReadCaps.default,
      rows: RowsHold = null,
      claim: SqlRowsClaim = SqlRowsClaim.default
  )(implicit ec: ExecutionContext): Future[Either[String, Seq[Map[String, JsValue]]]] =
    executePooledRaw(source, maxRows, resolveHost, isBlocked, registry, caps, rows, claim).map(_.left.map(failureMessage))

  private def executePooledRaw(
      source: SqlSource,
      maxRows: Int,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      registry: SqlPoolRegistry,
      caps: SqlReadCaps,
      rows: RowsHold,
      claim: SqlRowsClaim
  )(implicit ec: ExecutionContext): Future[Either[Throwable, Seq[Map[String, JsValue]]]] =
    if (source.config.dialect != "postgresql") executeRaw(source.config, maxRows, resolveHost, isBlocked, caps, rows, claim)
    else SqlClaimedRead.runGuarded(source.config, maxRows, caps, rows, claim)(body =>
      SqlPooledAccess.withConnection(source, resolveHost, isBlocked, registry, caps.connectLimit)(body))

  /** HEL-534: [[inferSchema]] (100-row sample) for a saved source, pooled. */
  def inferSchemaPooled(
      source: SqlSource,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      registry: SqlPoolRegistry = SqlPoolRegistry.default,
      claim: SqlRowsClaim = SqlRowsClaim.default
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    executePooled(source, maxRows = 100, resolveHost, isBlocked, registry, claim = claim).map(_.flatMap(rows => inferSchema(rows)))

  /** HEL-534: [[fetch]] (the `maxRows + 1` truncation probe) for a saved source, pooled. */
  def fetchPooled(
      source: SqlSource,
      maxRows: Int,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      registry: SqlPoolRegistry = SqlPoolRegistry.default,
      caps: SqlReadCaps = SqlReadCaps.engine,
      rowsHold: RowsHold = null,
      @annotation.unused syncMarker: Option[SyncMarker] = None // HEL-606's seam: the query is the same with or without one
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    executePooledRaw(source, maxRows + 1, resolveHost, isBlocked, registry, caps, rowsHold, SqlRowsClaim.default).flatMap {
      case Right(rows)                      => Future.successful(Right(outcomeOf(rows, maxRows)))
      // A limit refusal fails the future with the named exception the run/dry-run/sample paths already surface (design D5); a deadline stays a Left.
      case Left(SqlReadLimitException(msg)) => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(source.name, msg)))
      // HEL-1987 D3: the rows pool being full is a busy refusal (503 + Retry-After on every route), named for the source.
      // HEL-1864 D4: a TLS refusal of a `verify` source is a config refusal (422) named for the source, exactly like a read limit.
      case Left(_: SqlTlsRefusedException)  => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(source.name, SqlTls.RefusedMessage)))
      case Left(SqlRowsBusyException(msg))  => Future.failed(new SourceReadLimitException(SourceReadLimits.forSource(source.name, msg), busy = true))
      case Left(e)                          => Future.successful(Left(failureMessage(e)))
    }

  /** Converts rows to the shared row shape and runs schema inference via the
   *  `SchemaInferenceEngine.inferSchemaFromRows` facade (HEL-473). */
  def inferSchema(rows: Seq[Map[String, JsValue]]): Either[String, InferredSchema] =
    SchemaInferenceEngine.inferSchemaFromRows(toRows(rows))

  /** Converts rows to a JsArray (used for preview responses). */
  def toRows(rows: Seq[Map[String, JsValue]]): Vector[JsValue] =
    rows.map(row => JsObject(row)).toVector


  /** HEL-547 D7: guards the configured query, opens a connection and runs a `SELECT 1` probe through
   *  [[SqlConnectionProbe]] -- never the configured query. Uses `scala.concurrent.blocking` on the caller-supplied `ec`,
   *  matching `execute`. A failure is a curated message ("SQL connection failed" is distinct from `execute`'s
   *  "SQL execution failed", so log/test consumers can't confuse them). */
  def testConnection(
      config: SqlSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    testConnection(config, resolveContext, resolveHost, isBlocked, SqlReadCaps.default)

  /** HEL-2256: [[testConnection]] with the limits its connection is opened under (the trait method above uses the defaults). */
  def testConnection(
      config: SqlSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      caps: SqlReadCaps
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    Future {
      blocking {
        SqlConnectionProbe.test(config.query, config.dialect, () => connect(config, resolveHost, isBlocked, caps = caps), caps)
      }
    }

  /** Forwards to the existing `execute`/`inferSchema(rows)` methods on the caller-supplied `ec`,
   *  matching `SourceService.inferSql`'s existing `maxRows = 100` sample size. */
  def inferSchema(
      config: SqlSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    inferSchema(config, resolveContext, resolveHost, isBlocked, SqlRowsClaim.default)

  /** HEL-2000 D2: [[inferSchema]] with the pool and budget its own request-bound unit claims from (the trait method above is the default). */
  def inferSchema(
      config: SqlSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      claim: SqlRowsClaim
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    execute(config, maxRows = SchemaReadRows, resolveHost, isBlocked, claim = claim).map(_.flatMap(rows => inferSchema(rows)))

  private[helio] val SchemaReadRows = 100

  /** HEL-2239: the rows claim a schema read ([[inferSchema]]) takes before it runs, so a caller can see beforehand whether it fits. */
  def schemaReadClaimBytes(dialect: String): Long =
    SourceReadLimits.sqlClaimBytes(SchemaReadRows, SqlReadCaps.default.driverReserve(dialect), SqlReadCaps.default.budgetBytes)

  /** HEL-861 design D3: probes with `maxRows + 1` — the JDBC cap (`execute`'s `setMaxRows`) never
   *  lets rows beyond the cap arrive, so the true total is unknowable without a second `COUNT(*)`
   *  query. If the `(maxRows + 1)`-th row arrives, more rows provably exist; if it does not, the
   *  result is provably complete. `execute` itself is unchanged — this `+ 1` lives only here, so
   *  `inferSchema` (100) and `previewSql` (10) keep their current behaviour. `availableRowCount`
   *  stays `None`: proving truncation this way does not reveal the true total. */
  def fetch(
      config: SqlSourceConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      @annotation.unused syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext)
      : Future[Either[String, FetchOutcome]] =
    execute(config, maxRows + 1, resolveHost, isBlocked, SqlReadCaps.engine).map(_.map(outcomeOf(_, maxRows)))

  private def outcomeOf(rows: Seq[Map[String, JsValue]], maxRows: Int): FetchOutcome = {
    val all = toRows(rows)
    FetchOutcome(all.take(maxRows), truncated = all.size > maxRows, availableRowCount = None)
  }
}
