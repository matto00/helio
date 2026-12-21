package com.helio.domain.connectors

import com.google.api.client.http.HttpResponseException
import com.google.auth.http.HttpTransportFactory
import com.google.auth.oauth2.ServiceAccountCredentials
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{AuthenticatedUser, BigQuerySourceConfig, InferredSchema, UserId}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialDecryptionFailed, ConnectorCredentialRepository}
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json.JsValue

import java.net.{InetAddress, URI}
import java.util.{List => JList}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.{Failure, Success, Try}

/** HEL-527: dependency-free companion: the metadata `ConnectorRegistry` reads, the fixed scope, token endpoint and billing cap, and the
 *  pure pieces (credentials, messages, name checks) the specs test without a network call. */
object BigQueryConnectorDriver {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "bigquery",
    displayName = "Google BigQuery",
    supportsIncremental = false,
    authKind = "service_account",
    transport = ConnectorTransport.Http,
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
  def refusedMessage(guard: String): String = s"BigQuery sources are read-only: $guard"
  val AuthMessage: String = "BigQuery authentication failed: Google refused the service-account key"

  private val ProjectPattern = "[A-Za-z0-9_:.\\-]{1,128}"
  private val DatasetPattern = "[A-Za-z0-9_]{1,1024}"
  private val TablePattern   = "[A-Za-z0-9_\\-$ ]{1,1024}"
  private val LocationPattern = "[A-Za-z0-9\\-]{1,64}"

  /** The credentials of `key` with the read-only scope and Google's token endpoint pinned. Built from the validated fields, never from the
   *  key file (which names its own `token_uri`). `transport` is a test seam for the token call. */
  def scopedCredentials(key: ServiceAccountKey, transport: Option[HttpTransportFactory] = None): ServiceAccountCredentials = {
    val b = ServiceAccountCredentials.newBuilder()
      .setClientEmail(key.clientEmail)
      .setPrivateKey(key.privateKey)
      .setScopes(JList.of(Scope))
      .setTokenServerUri(URI.create(TokenUri))
    key.privateKeyId.foreach(b.setPrivateKeyId)
    key.projectId.foreach(b.setProjectId)
    transport.foreach(b.setHttpTransportFactory)
    b.build()
  }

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
 *  A key is read with its OWNER's id (`ConnectorCredentialRepository.decryptForUse`), so a shared viewer's run decrypts the owner's key.
 *  One 30 s deadline covers the token, the dry run, the query and every page. This code returns neither the key, a token, nor a google-auth
 *  exception message: every failure maps to curated text, and an upstream error body has the token scrubbed from it. It logs none of them
 *  itself; the shared REST issuer's own log line for an unparseable response body is outside this class (HEL-2203). */
class BigQueryConnectorDriver(
    val credentialRepo: ConnectorCredentialRepository,
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    totalTimeout: FiniteDuration = SourceReadLimits.SqlReadTimeoutSeconds.seconds
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[BigQuerySourceConfig] {

  import BigQueryConnectorDriver._

  override val metadata: ConnectorMetadata = BigQueryConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private val log    = LoggerFactory.getLogger(classOf[BigQueryConnectorDriver])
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
    Future {
      blocking {
        Try(scopedCredentials(key, tokenTransport).refreshAccessToken().getTokenValue) match {
          case Success(t) if t != null && t.nonEmpty => Right(t)
          case Success(_)                            => Left(AuthMessage)
          case Failure(e) =>
            log.warn(s"BigQuery token exchange failed: ${e.getClass.getName}${e match { case h: HttpResponseException => s" status=${h.getStatusCode}"; case _ => "" }}")
            Left(AuthMessage)
        }
      }
    }

  private def ownerOf(ctx: ConnectorResolveContext): Either[String, UserId] = ctx match {
    case ConnectorResolveContext.Owned(user) => Right(user.id)
    case ConnectorResolveContext.Internal    => Left("A BigQuery source is read with its owner's key; the owner is required")
  }

  /** The full read: validate, key, token, then `body` with a reader on one shared deadline. A deadline that passes first is the timeout message. */
  private def withReader[A](config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]])(
      body: BigQueryReader => Future[Either[String, A]]
  ): Future[Either[String, A]] =
    validateConfig(config) match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        val deadline = totalTimeout.fromNow
        val timeout  = s"BigQuery query did not finish within ${totalTimeout.toSeconds} s"
        val run = Future.unit.flatMap(_ => keySource()).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(key) =>
            accessToken(key).flatMap {
              case Left(err)    => Future.successful(Left(err))
              case Right(token) => body(new BigQueryReader(apiBase, issuer.issueAndParse(_), deadline, totalTimeout, token, system))
            }
        }.recover { case e =>
          log.warn(s"BigQuery read failed: ${e.getClass.getName}")
          Left("BigQuery read failed")
        }
        val expiry = pattern.after(totalTimeout)(Future.successful(Left(timeout): Either[String, A]))(system)
        Future.firstCompletedOf(Seq(run, expiry))
    }

  /** Reads up to `want` rows in the config's mode. A query is dry-run first (SELECT, within 1 GiB), then run. */
  private def read(config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], want: Int): Future[Either[String, BqResult]] =
    withReader(config, keySource) { reader =>
      val result =
        if (config.query.exists(_.trim.nonEmpty)) reader.dryRun(config).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(()) => reader.query(config, want)
        }
        else reader.table(config, want)
      result.map(_.flatMap(r => BigQueryTypes.sameHashRefusal(r.schema).toLeft(r)))
    }

  override def testConnection(
      config: BigQuerySourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    ownerOf(resolveContext) match {
      case Left(err) => Future.successful(Left(err))
      case Right(owner) => testWithKey(config, () => loadKey(config, owner))
    }

  /** The connection test before a source exists: the key comes from the create request, not from storage. Bills nothing (a dry run). */
  def testWithKey(config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]]): Future[Either[String, Unit]] =
    withReader(config, keySource)(reader => if (config.query.exists(_.trim.nonEmpty)) reader.dryRun(config) else reader.tableCheck(config))

  /** Schema inference before a source exists (the `/infer` route), the key from the request. */
  def inferSchemaWithKey(config: BigQuerySourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]]): Future[Either[String, InferredSchema]] =
    read(config, keySource, 100).map(_.map(r => BigQueryTypes.inferredSchema(r.schema, r.total)))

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
    inferSchemaWithKey(config, () => loadKey(config, ownerId))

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
    RowsUnit.run(rows, SourceReadLimits.restClaimBytes(maxRows + 1)) { account =>
      read(config, () => loadKey(config, ownerId), maxRows + 1).map(_.flatMap { r =>
        val kept = r.rows.take(maxRows).map(BigQueryTypes.row(r.schema, _): JsValue)
        if (account != null && !account.charge(RestRowEstimate.bytes(kept))) Left(SourceReadLimits.SourceRowsBusyMessage)
        else Right(FetchOutcome(kept, truncated = r.rows.size > maxRows, availableRowCount = r.total))
      })
    }
}
