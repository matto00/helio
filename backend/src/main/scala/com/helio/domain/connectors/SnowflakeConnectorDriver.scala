package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{InferredSchema, SnowflakeSourceConfig, UserId}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialDecryptionFailed, ConnectorCredentialRepository}
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json.JsValue

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-542: dependency-free companion: the metadata `ConnectorRegistry` reads, the fixed messages and the config check. */
object SnowflakeConnectorDriver {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "snowflake",
    displayName = "Snowflake",
    supportsIncremental = false,
    authKind = "key_pair",
    transport = ConnectorTransport.Http,
    billedPerRead = true,
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "account", label = "Account identifier", secret = false),
      ConnectorFieldDescriptor(name = "user", label = "User", secret = false),
      ConnectorFieldDescriptor(name = "warehouse", label = "Warehouse", secret = false),
      ConnectorFieldDescriptor(name = "role", label = "Role", secret = false),
      ConnectorFieldDescriptor(name = "query", label = "Query", secret = false),
      ConnectorFieldDescriptor(name = "privateKey", label = "Private key", secret = true)
    )
  )

  /** What goes through the run engine: pipeline runs. The server refuses a step or Output preview of a billed source (HEL-2288). */
  val RunTimeout: FiniteDuration = SourceReadLimits.SqlReadTimeoutSeconds.seconds
  /** Test, infer, create, refresh, preview and sample: under Pekko's 20 s request timeout, so a slow create still answers. */
  val InteractiveTimeout: FiniteDuration = 15.seconds

  val AuthMessage: String             = "Snowflake sign-in failed: Snowflake refused the key pair"
  val UnavailableMessage: String      = "Snowflake is not available for this source right now"
  val UnreachableMessage: String      = "Snowflake could not be reached"
  val FailedMessage: String           = "Snowflake read failed"
  val KeyMissingMessage: String       = "The stored Snowflake private key is missing; recreate the source"
  val KeyUndecryptableMessage: String = "The stored Snowflake private key could not be decrypted"

  def timeoutMessage(limit: FiniteDuration): String =
    s"Snowflake did not finish the read within ${math.max(1L, limit.toSeconds)} s; a suspended warehouse may still have been starting, so try again"

  def refusedMessage(guard: String): String = s"Snowflake sources are read-only: $guard"

  private val MaxNameLength = 255

  private def name(value: String, label: String): Either[String, Unit] =
    if (value.trim.isEmpty) Left(s"$label is required")
    else if (value.length > MaxNameLength || value.exists(Character.isISOControl(_))) Left(s"Invalid $label: at most $MaxNameLength characters and no control characters")
    else Right(())

  /** Every field of `config`, before anything is stored or sent: the parsed account and the statement to send (the query without its trailing
   *  `;`). Fixed messages that never quote the input. */
  def validateConfig(config: SnowflakeSourceConfig): Either[String, (SnowflakeAccount, String)] =
    for {
      account <- SnowflakeAccount.parse(config.account)
      _       <- name(config.user, "user")
      _       <- name(config.warehouse, "warehouse")
      _       <- name(config.role, "role")
      _       <- config.database.fold[Either[String, Unit]](Right(()))(name(_, "database"))
      _       <- config.schema.fold[Either[String, Unit]](Right(()))(name(_, "schema"))
      _       <- Either.cond(config.query.trim.nonEmpty, (), "query is required")
      query   <- ReadOnlySqlGuard.snowflakeStatement(config.query).left.map(refusedMessage)
    } yield (account, query)

  private val InferRows   = 1
  private val PreviewRows = 10
}

/** HEL-542: reads a Snowflake query over the SQL REST API with the stored key pair, on the `http` transport. Every read first asks `ownerGate`
 *  whether `snowflakeSource` is on for the source's owner, or for the caller of a draft (fail closed; a driver built without a gate refuses every
 *  read), and only then reads the key, with its OWNER's id. The statement is compiled by Snowflake with `EXPLAIN` before it runs (D5 layer 2).
 *  One deadline covers every lookup, connection, reply and wait. Nothing here returns or logs the key or a token. */
class SnowflakeConnectorDriver(
    val credentialRepo: ConnectorCredentialRepository,
    ownerGate: UserId => Future[Option[Boolean]] = _ => Future.successful(None),
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    totalTimeout: FiniteDuration = SnowflakeConnectorDriver.RunTimeout,
    interactiveTimeout: FiniteDuration = SnowflakeConnectorDriver.InteractiveTimeout,
    rowsPool: WeightedReadPool = SourceRowsPool.shared,
    defaultReadPools: DefaultReadPools = DefaultReadPools.shared,
    limits: SnowflakeLimits = SnowflakeLimits.Default
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[SnowflakeSourceConfig] {

  import SnowflakeConnectorDriver._

  override val metadata: ConnectorMetadata = SnowflakeConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(classOf[SnowflakeConnectorDriver])
  private val http                          = new SnowflakeHttp(resolveHost, isBlocked, limits)

  /** The shared request pools seen with a 10 s wait at most, as the BigQuery driver: a request that cannot get a slot in that time is busy. */
  private val requestPools: DefaultReadPools = new DefaultReadPools(
    defaultReadPools.body, defaultReadPools.parse, defaultReadPools.slots,
    defaultReadPools.acquireTimeout.min(SourceReadLimits.SourceRowsRequestWaitSeconds.seconds), defaultReadPools.budgetBytes
  )

  /** The account's origin. A test points it at a loopback fake. */
  protected def apiBase(account: SnowflakeAccount): String = s"https://${account.host}"

  /** The decrypted, validated key of `config`'s stored credential, read as `ownerId`. */
  protected def loadKey(config: SnowflakeSourceConfig, ownerId: UserId): Future[Either[String, SnowflakePrivateKey]] =
    credentialRepo.decryptForUse(config.credentialId, ownerId).map {
      case None      => Left(KeyMissingMessage)
      case Some(pem) => SnowflakePrivateKey.parse(pem)
    }.recover { case _: ConnectorCredentialDecryptionFailed => Left(KeyUndecryptableMessage) }

  /** Test seams: what one read received and holds. */
  private[connectors] def meterCreated(meter: SnowflakeMeter): Unit = ()
  private[connectors] def heldCreated(held: SnowflakeHeldRows): Unit = ()

  /** One read on one deadline: validate, the owner's flag, the key, then `body` with the statements and the statement text. When the read has its
   *  answer, `held` is closed, the reservations are given back and a statement still running is cancelled. */
  private def withStatements[A](
      config: SnowflakeSourceConfig,
      keySource: () => Future[Either[String, SnowflakePrivateKey]],
      principal: UserId,
      timeout: FiniteDuration,
      held: Option[SnowflakeHeldRows]
  )(body: (SnowflakeStatements, String) => Future[Either[String, A]]): Future[Either[String, A]] =
    validateConfig(config) match {
      case Left(err) => Future.successful(Left(err))
      case Right((account, query)) =>
        val deadline = timeout.fromNow
        val timedOut = timeoutMessage(timeout)
        val reads    = ReadReservations(requestPools)
        reads.principal = principal.value
        val meter = new SnowflakeMeter(limits.replyBytes)
        meterCreated(meter)
        val statements = new SnowflakeStatements(apiBase(account), config, http, reads, meter, deadline, timedOut)
        def signedIn: Future[Either[String, A]] = keySource().flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(key) =>
            statements.authorize(key.jwt(account, config.user, Instant.now()))
            body(statements, query)
        }
        val run: Future[Either[String, A]] = Future.unit.flatMap(_ => ownerGate(principal)).flatMap {
          case Some(true)  => signedIn
          case Some(false) => Future.successful(Left(FeatureFlags.SnowflakeSourceOffMessage))
          case None        => Future.successful(Left(UnavailableMessage))
        }.recover { case e =>
          log.warn(s"Snowflake read failed: ${e.getClass.getName}")
          Left(FailedMessage)
        }.map(ObjectStorageDriverCore.settle(_, !deadline.hasTimeLeft(), timedOut))
        val expiry = pattern.after(timeout)(Future.successful(Left(timedOut): Either[String, A]))(system)
        Future.firstCompletedOf(Seq(run, expiry)).transform { outcome =>
          statements.end()
          held.foreach(_.close())
          reads.finish()
          outcome
        }
    }

  private def rowsPerResult(config: SnowflakeSourceConfig, want: Int): Int =
    math.max(SourceReadLimits.storedRowCap(config.rowCap).getOrElse(SourceReadLimits.DefaultRowCap) + 1, want)

  /** Up to `want` rows: `EXPLAIN` first, and the query itself only when Snowflake compiled it. */
  private def readRows(config: SnowflakeSourceConfig, principal: UserId, account: RowsAccount, want: Int, timeout: FiniteDuration, keySource: () => Future[Either[String, SnowflakePrivateKey]]): Future[Either[String, Vector[JsValue]]] = {
    val held = new SnowflakeHeldRows(account, limits.heldBytes, want)
    heldCreated(held)
    val rows = rowsPerResult(config, want)
    withStatements(config, keySource, principal, timeout, Some(held)) { (statements, query) =>
      statements.execute(SnowflakeStatements.explain(query), rows, SnowflakeReplySink.Discard).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(()) => statements.execute(query, rows, held).map(_.map(_ => held.snapshot))
      }
    }
  }

  private def ownerOf(ctx: ConnectorResolveContext): Either[String, UserId] = ctx match {
    case ConnectorResolveContext.Owned(user) => Right(user.id)
    case ConnectorResolveContext.Internal    => Left("A Snowflake source is read with its owner's key; the owner is required")
  }

  /** The connection test before a source exists, the key from the create request: only the `EXPLAIN`, so no warehouse is started. */
  def testWithKey(config: SnowflakeSourceConfig, keySource: () => Future[Either[String, SnowflakePrivateKey]], caller: UserId): Future[Either[String, Unit]] =
    withStatements(config, keySource, caller, interactiveTimeout, None) { (statements, query) =>
      statements.execute(SnowflakeStatements.explain(query), rowsPerResult(config, 0), SnowflakeReplySink.Discard)
    }

  /** Schema inference before a source exists (the `/infer` route): the query as a subquery with `LIMIT 0`, the types as Snowflake reports them. */
  def inferSchemaWithKey(config: SnowflakeSourceConfig, keySource: () => Future[Either[String, SnowflakePrivateKey]], caller: UserId): Future[Either[String, InferredSchema]] =
    RowsUnit.run(null, SourceReadLimits.bigQueryClaimBytes(InferRows, limits.heldBytes), rowsPool) { account =>
      val held = new SnowflakeHeldRows(account, limits.heldBytes, InferRows)
      heldCreated(held)
      withStatements(config, keySource, caller, interactiveTimeout, Some(held)) { (statements, query) =>
        statements.execute(SnowflakeStatements.schemaOf(query), rowsPerResult(config, InferRows), held).map(_.flatMap { _ =>
          if (held.hasColumns) Right(SnowflakeTypes.inferredSchema(held.schema)) else Left(SnowflakeMessages.NoSchemaMessage)
        })
      }
    }

  def inferSchemaFor(config: SnowflakeSourceConfig, ownerId: UserId): Future[Either[String, InferredSchema]] =
    inferSchemaWithKey(config, () => loadKey(config, ownerId), ownerId)

  override def testConnection(
      config: SnowflakeSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => testWithKey(config, () => loadKey(config, owner), owner)
    }

  override def inferSchema(
      config: SnowflakeSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => inferSchemaFor(config, owner)
    }

  override def fetch(
      config: SnowflakeSourceConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      @annotation.unused syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => fetchInUnit(config, maxRows, owner, null)
    }

  /** The rows a source preview shows: the first 10, under the interactive deadline, with the statements a run sends. */
  def preview(config: SnowflakeSourceConfig, ownerId: UserId): Future[Either[String, FetchOutcome]] =
    RowsUnit.run(null, SourceReadLimits.bigQueryClaimBytes(PreviewRows, limits.heldBytes), rowsPool) { account =>
      readRows(config, ownerId, account, PreviewRows, interactiveTimeout, () => loadKey(config, ownerId))
        .map(_.map(rows => FetchOutcome(rows, truncated = false, availableRowCount = None)))
    }

  /** The run path's read (`EngineSourceLoadOps`): the rows-pool claim first, then the read. `rows` is the run's unit, or `null` for a standalone
   *  unit on the shared pool. Reads `maxRows + 1` rows so truncation is proven, never guessed. */
  def fetchInUnit(config: SnowflakeSourceConfig, maxRows: Int, ownerId: UserId, rows: RowsHold): Future[Either[String, FetchOutcome]] =
    RowsUnit.run(rows, SourceReadLimits.bigQueryClaimBytes(maxRows + 1, limits.heldBytes), rowsPool) { account =>
      readRows(config, ownerId, account, maxRows + 1, totalTimeout, () => loadKey(config, ownerId))
        .map(_.map(r => FetchOutcome(r.take(maxRows), truncated = r.size > maxRows, availableRowCount = None)))
    }
}
