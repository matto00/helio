package com.helio.domain.connectors

import com.google.auth.http.HttpTransportFactory
import com.google.auth.oauth2.ServiceAccountCredentials
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{AuthenticatedUser, BigQuerySourceConfig, InferredSchema, UserId}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialDecryptionFailed, ConnectorCredentialRepository}
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-527: dependency-free companion: the metadata `ConnectorRegistry` reads, the fixed scope, token endpoint and billing cap, and the
 *  pure pieces (credentials, messages, name checks) the specs test without a network call. */
object BigQueryConnectorDriver {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "bigquery",
    displayName = "Google BigQuery",
    supportsIncremental = false,
    authKind = "service_account",
    transport = ConnectorTransport.Http,
    billedPerRead = true,
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "projectId", label = "Project ID", secret = false),
      ConnectorFieldDescriptor(name = "serviceAccountKey", label = "Service account key", secret = true)
    )
  )

  /** The only scope ever requested. The v2 discovery document lists `bigquery`, `cloud-platform` and `cloud-platform.read-only` for every method
   *  the connector calls and declares no `bigquery.readonly`; the service account's IAM roles stay the real boundary. */
  val Scope: String = "https://www.googleapis.com/auth/cloud-platform.read-only"
  val TokenUri: String = ServiceAccountKey.TokenUri

  /** The fixed billing cap (owner ruling): a query estimated above it is refused, and the real query carries it as `maximumBytesBilled`. */
  val BillingCapBytes: Long = 1073741824L

  val NotSelectMessage: String = "BigQuery did not confirm a read-only SELECT; only SELECT queries are read"
  val NoEstimateMessage: String = "BigQuery did not report a byte estimate for this query, so it was not run"
  def overCapMessage(bytes: Long): String =
    f"BigQuery estimates this query would process ${bytes / 1073741824.0}%.1f GiB, over the 1 GiB limit; narrow the query"
  /** HEL-2321: a description after a config edit that held no columns. Saving again asks BigQuery the same thing, so it says not to: a
   *  query's columns come from running it ("Re-read columns"), a table without any has none to give. */
  private val NoColumnsKept = "BigQuery did not return the columns. The edit is saved and the old columns stay; "
  val NoQueryColumnsMessage: String =
    NoColumnsKept + "saving again does not help. \"Re-read columns\" in the source's settings, or a refresh over the API, runs the query, which is billed"
  val NoTableColumnsMessage: String = NoColumnsKept + "the table has none to give, so choose another table"
  def refusedMessage(guard: String): String = s"BigQuery sources are read-only: $guard"
  val AuthMessage: String = "BigQuery authentication failed: Google refused the service-account key"
  val UnavailableMessage: String = "Google BigQuery is not available for this source right now"

  private val ProjectPattern = "[A-Za-z0-9_:.\\-]{1,128}"
  private val DatasetPattern = "[A-Za-z0-9_]{1,1024}"
  private val TablePattern   = "[A-Za-z0-9_\\-$ ]{1,1024}"
  private val LocationPattern = "[A-Za-z0-9\\-]{1,64}"

  /** The credentials of `key` with the read-only scope and Google's token endpoint pinned. Built from the validated fields, never from the
   *  key file (which names its own `token_uri`). `transport` is a test seam for the token call. */
  def scopedCredentials(key: ServiceAccountKey, transport: Option[HttpTransportFactory] = None): ServiceAccountCredentials =
    tokens.credentials(key, transport)

  /** The shared token exchange (HEL-564 extracted it, behaviour unchanged): the read-only scope, Google's pinned endpoint, curated failure text. */
  private[connectors] val tokens = new GoogleServiceAccountToken(Scope, AuthMessage, LoggerFactory.getLogger(classOf[BigQueryConnectorDriver]))

  /** Create-time and read-time shape check: exactly one read mode, plain identifiers (they go into a URL path), and for a query the
   *  read-only guard. Input-free messages. */
  def validateConfig(config: BigQuerySourceConfig): Either[String, Unit] = {
    val queryMode = config.query.exists(_.trim.nonEmpty)
    val tableMode = config.dataset.exists(_.nonEmpty) || config.table.exists(_.nonEmpty)
    if (queryMode == tableMode) Left("Provide either a query, or a dataset and a table, but not both and not neither")
    else if (!config.projectId.matches(ProjectPattern)) Left("Invalid project id: only letters, digits, '-', '_', ':' and '.' are allowed")
    else if (config.location.exists(l => !l.matches(LocationPattern))) Left("Invalid location")
    else if (queryMode) ReadOnlySqlGuard.check(config.query.get, ReadOnlySqlGuard.BigQuery).left.map(refusedMessage)
    else if (!config.dataset.exists(_.matches(DatasetPattern))) Left("Invalid dataset name: only letters, digits and '_' are allowed")
    else if (!config.table.exists(_.matches(TablePattern))) Left("Invalid table name: only letters, digits, '_', '-', '$' and spaces are allowed")
    else Right(())
  }
}

/** HEL-527: reads a BigQuery query result or table with a stored service-account key, on the `http` transport. API calls go through the
 *  REST transport's SSRF-guarded issuer. Two override hooks make it testable without Google: `apiBase` (the stub's address) and
 *  `accessToken` (no token endpoint); `loadKey` replaces the credential-repository decrypt.
 *
 *  Every read first asks `ownerGate` whether the `bigquerySource` flag is on for the source's owner, or for the caller of a draft (HEL-2252,
 *  fail closed: no answer is "not available"); a driver built without a gate refuses every read.
 *
 *  A key is read with its OWNER's id (`ConnectorCredentialRepository.decryptForUse`), so a shared viewer's run decrypts the owner's key.
 *  One 30 s deadline covers the token, the dry run, the query and every page. This code returns neither the key, a token, nor a google-auth
 *  exception message: every failure maps to curated text, and an upstream error body has the token scrubbed from it. It logs none of them
 *  itself; the shared REST issuer's own log line for an unparseable response body is outside this class (HEL-2203). */
class BigQueryConnectorDriver(
    val credentialRepo: ConnectorCredentialRepository,
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    totalTimeout: FiniteDuration = SourceReadLimits.SqlReadTimeoutSeconds.seconds,
    // HEL-2211 seams: the shared request pools and rows pool a read draws from, and its total limit. A spec injects small ones.
    defaultReadPools: DefaultReadPools = DefaultReadPools.shared,
    rowsPool: WeightedReadPool = SourceRowsPool.shared,
    readBudgetBytes: Long = SourceReadLimits.BigQueryReadBudgetBytes,
    // HEL-2252: is `bigquerySource` on for this user? The default answers nothing, so a driver built without a gate refuses every read.
    ownerGate: UserId => Future[Option[Boolean]] = _ => Future.successful(None)
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[BigQuerySourceConfig] {

  import BigQueryConnectorDriver._

  override val metadata: ConnectorMetadata = BigQueryConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private val log    = LoggerFactory.getLogger(classOf[BigQueryConnectorDriver])
  private val InferRows = 100
  private val issuer = new RestRequestIssuer(resolveHost, isBlocked)

  /** Root of the REST API, ending in `/bigquery/v2/` (the discovery document's `rootUrl` + `servicePath`). */
  protected def apiBase: String = "https://bigquery.googleapis.com/bigquery/v2/"

  /** The decrypted, validated key of `config`'s stored credential, read as `ownerId`. */
  protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
    credentialRepo.decryptForUse(config.credentialId, ownerId).map {
      case None       => Left("The stored service-account key is missing; recreate the source")
      case Some(json) => ServiceAccountKey.parse(json)
    }.recover { case _: ConnectorCredentialDecryptionFailed => Left("The stored service-account key could not be decrypted") }

  /** Test seam for the real token exchange (a stubbed `400 invalid_grant`); production uses google-auth's own transport. */
  protected def tokenTransport: Option[HttpTransportFactory] = None

  /** One access token for one read. `refreshAccessToken` blocks (and retries with backoff), so it runs inside `blocking`; the read's
   *  deadline stops waiting for it. The mapping is by exception type, never by message. */
  protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] =
    BigQueryConnectorDriver.tokens.accessToken(key, tokenTransport)

  private def ownerOf(ctx: ConnectorResolveContext): Either[String, UserId] = ctx match {
    case ConnectorResolveContext.Owned(user) => Right(user.id)
    case ConnectorResolveContext.Internal    => Left("A BigQuery source is read with its owner's key; the owner is required")
  }

  /** Test seam: sees the rows one read holds, so a spec can check they are dropped at the deadline while a request is still in flight. */
  private[connectors] def heldCreated(held: BigQueryHeldRows): Unit = ()

  /** The shared request pools seen with a 10 s wait (never longer than the injected one): a request that cannot get a slot or a pool in that time
   *  is refused busy, so a query that was never sent is not reported as slow. REST reads keep their own wait. */
  private[connectors] val requestPools: DefaultReadPools = new DefaultReadPools(
    defaultReadPools.body, defaultReadPools.parse, defaultReadPools.slots,
    defaultReadPools.acquireTimeout.min(SourceReadLimits.SourceRowsRequestWaitSeconds.seconds), defaultReadPools.budgetBytes
  )

  /** The full read: validate, the owner's flag, key, token, then `body` with a reader on one shared deadline. A deadline that passes first is the timeout message.
   *  One `ReadReservations` (for `principal`) and one `BigQueryHeldRows` (charged to `account`, `null` for none) serve the read; both are closed in the
   *  same step that answers, so at the deadline the rows are dropped even while a request is still in flight. */
  private def withReader[A](config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], principal: UserId, account: RowsAccount, want: Int)(
      body: BigQueryReader => Future[Either[String, A]]
  ): Future[Either[String, A]] =
    validateConfig(config) match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        val deadline = totalTimeout.fromNow
        val timeout  = s"BigQuery query did not finish within ${totalTimeout.toSeconds} s"
        val reads    = ReadReservations(requestPools)
        reads.principal = principal.value
        val held = new BigQueryHeldRows(account, readBudgetBytes, want)
        heldCreated(held)
        val issue = (request: HttpRequest, bodyTimeout: () => Option[FiniteDuration]) => issuer.issuePage(request, bodyTimeout = bodyTimeout, reads = reads).map(_.map(p => BqReply(p.json, p.bodyBytes)))
        def authorised: Future[Either[String, A]] = keySource().flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(key) =>
            accessToken(key).flatMap {
              case Left(err)    => Future.successful(Left(err))
              case Right(token) => body(new BigQueryReader(apiBase, issue, issuer.defaultLimit, reads, held, deadline, totalTimeout, token, system))
            }
        }
        // HEL-2252: the flag first, so a refused read decrypts no key and sends no request.
        val run: Future[Either[String, A]] = Future.unit.flatMap(_ => ownerGate(principal)).flatMap {
          case Some(true)  => authorised
          case Some(false) => Future.successful(Left(FeatureFlags.BigQuerySourceOffMessage))
          case None        => Future.successful(Left(UnavailableMessage))
        }.recover { case e =>
          log.warn(s"BigQuery read failed: ${e.getClass.getName}")
          Left("BigQuery read failed")
        }
        val expiry = pattern.after(totalTimeout)(Future.successful(Left(timeout): Either[String, A]))(system)
        Future.firstCompletedOf(Seq(run, expiry)).transform { r => held.close(); reads.finish(); r }
    }

  /** Reads up to `want` rows in the config's mode. A query is dry-run first (SELECT, within 1 GiB), then run. */
  private def read(config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], principal: UserId, account: RowsAccount, want: Int): Future[Either[String, BqResult]] =
    withReader(config, keySource, principal, account, want) { reader =>
      if (config.query.exists(_.trim.nonEmpty)) reader.dryRun(config).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(()) => reader.query(config, want)
      }
      else reader.table(config, want)
    }

  override def testConnection(
      config: BigQuerySourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    ownerOf(resolveContext) match {
      case Left(err) => Future.successful(Left(err))
      case Right(owner) => testWithKey(config, () => loadKey(config, owner), owner)
    }

  /** The connection test before a source exists: the key comes from the create request, not from storage. Bills nothing (a dry run). Its request
   *  slots are taken under `caller`, the user who sent the key. */
  def testWithKey(config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], caller: UserId): Future[Either[String, Unit]] =
    withReader(config, keySource, caller, null, 0)(reader => if (config.query.exists(_.trim.nonEmpty)) reader.dryRun(config) else reader.tableCheck(config))

  /** HEL-2321: the columns of a stored source after a config edit, found without a billed read ([[BigQueryReader.describe]]). */
  def describeFor(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, InferredSchema]] =
    withReader(config, () => loadKey(config, ownerId), ownerId, null, 0)(_.describe(config).map(_.map(r => BigQueryTypes.inferredSchema(r.schema, r.total))))

  /** Schema inference before a source exists (the `/infer` route), the key from the request. Its rows are a unit of their own on the rows pool
   *  (the same claim a 100-row read takes), and its slots are taken under `caller`. */
  def inferSchemaWithKey(config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], caller: UserId): Future[Either[String, InferredSchema]] =
    RowsUnit.run(null, SourceReadLimits.bigQueryClaimBytes(InferRows, readBudgetBytes), rowsPool) { account =>
      read(config, keySource, caller, account, InferRows).map(_.map(r => BigQueryTypes.inferredSchema(r.schema, r.total)))
    }

  override def inferSchema(
      config: BigQuerySourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    ownerOf(resolveContext) match {
      case Left(err) => Future.successful(Left(err))
      case Right(owner) => inferSchemaFor(config, owner)
    }

  /** The schema BigQuery reports (types and modes, not sniffed from values) for a 100-row sample. */
  def inferSchemaFor(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, InferredSchema]] =
    inferSchemaWithKey(config, () => loadKey(config, ownerId), ownerId)

  override def fetch(
      config: BigQuerySourceConfig,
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

  /** The run path's read (`EngineSourceLoadOps`): the rows-pool claim first, as the REST and SQL reads take it, then the read. `rows` is the
   *  run's unit, or `null` for a standalone unit on the shared pool. Reads `maxRows + 1` rows so truncation is proven, never guessed. */
  def fetchInUnit(config: BigQuerySourceConfig, maxRows: Int, ownerId: UserId, rows: RowsHold): Future[Either[String, FetchOutcome]] =
    RowsUnit.run(rows, SourceReadLimits.bigQueryClaimBytes(maxRows + 1, readBudgetBytes), rowsPool) { account =>
      // The rows were counted against the pool one by one as they arrived (`BigQueryHeldRows`); nothing is charged again here.
      read(config, () => loadKey(config, ownerId), ownerId, account, maxRows + 1).map(_.map { r =>
        FetchOutcome(r.rows.take(maxRows), truncated = r.rows.size > maxRows, availableRowCount = r.total)
      })
    }
}
