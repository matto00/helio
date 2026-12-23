package com.helio.domain.connectors

import com.google.auth.http.HttpTransportFactory
import com.helio.domain.engine.{SchemaInferenceEngine, SourceReadLimits}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{GcsSourceConfig, InferredSchema, UserId}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialDecryptionFailed, ConnectorCredentialRepository}
import com.helio.services.sources.ContentSourceSupport
import com.helio.services.sources.formats.{ObjectFormat, ParquetChildProcess}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json.JsValue

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-564: dependency-free companion: the metadata `ConnectorRegistry` reads, the fixed read-only scope and the pure checks and messages. */
object GcsConnectorDriver {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "gcs",
    displayName = "Google Cloud Storage",
    supportsIncremental = false,
    authKind = "service_account",
    transport = ConnectorTransport.ObjectStorage,
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "bucket", label = "Bucket", secret = false),
      ConnectorFieldDescriptor(name = "objectKey", label = "Object path", secret = false),
      ConnectorFieldDescriptor(name = "serviceAccountKey", label = "Service account key", secret = true)
    )
  )

  /** The only scope ever requested: read access to objects (Cloud Storage's own `devstorage.read_only`). */
  val Scope: String = "https://www.googleapis.com/auth/devstorage.read_only"

  val AuthMessage: String        = "Cloud Storage authentication failed: Google refused the service-account key"
  val UnavailableMessage: String = "Google Cloud Storage is not available for this source right now"
  val FailedMessage: String      = "Cloud Storage read failed"
  /** The total deadline of one read: under Pekko's 20 s request timeout, so a slow create still answers with the fetch-error envelope. */
  val TotalTimeout: FiniteDuration = 15.seconds

  private[connectors] val tokens = new GoogleServiceAccountToken(Scope, AuthMessage, LoggerFactory.getLogger(classOf[GcsConnectorDriver]))

  /** GCS bucket naming: lowercase letters, digits, `-`, `_` and `.`; starts and ends with a letter or digit; 3 to 63 characters, or up to 222 for a
   *  dotted name whose dot-separated parts are each at most 63. */
  def validBucket(name: String): Boolean = {
    val partOk = (p: String) => p.nonEmpty && p.length <= 63 && p.matches("[a-z0-9]([a-z0-9_-]*[a-z0-9])?")
    name.length >= 3 && name.length <= 222 && !name.startsWith(".") && !name.endsWith(".") && name.split("\\.", -1).forall(partOk) &&
    (name.length <= 63 || name.contains("."))
  }

  /** Create-time and read-time shape check, before any request: bucket name, object key (1 to 1,024 UTF-8 bytes) and the format. Input-free messages. */
  def validateConfig(config: GcsSourceConfig): Either[String, Unit] =
    if (!validBucket(config.bucket)) Left("Invalid bucket name: use lowercase letters, digits, '-', '_' and '.', starting and ending with a letter or digit (3 to 63 characters)")
    else if (config.objectKey.isEmpty) Left("The object path is required")
    else if (config.objectKey.getBytes(StandardCharsets.UTF_8).length > 1024) Left("The object path is longer than 1,024 bytes")
    else ObjectFormat.resolve(config.format, config.objectKey).map(_ => ())
}

/** HEL-564: reads one object of a user's own Cloud Storage bucket with the service-account key stored for the source, on the `object_storage`
 *  transport. The vendor-neutral work (format, size cap, permit, parse) is [[ObjectStorageRead]]; the GCS requests are [[GcsObjectStoreClient]] over
 *  the egress-guarded [[GuardedObjectFetch]].
 *
 *  OWNER RULING (2026-12-23): ONLY the user's own key is ever used. This class never touches Application Default Credentials, the default credential
 *  chain, the metadata server or the uploads backend's credentials: the key comes from `loadKey` (the stored, decrypted key of this source, read as
 *  its owner) and a missing, undecryptable or malformed key ends the read with a curated message. `GcsNoAmbientCredentialsSpec` proves it with ambient
 *  credentials present and observable, and scans this file for the API names that would do otherwise.
 *
 *  Every read first asks `ownerGate` whether the `gcsSource` flag is on for the source's owner (fail closed: no answer is "not available"); a driver
 *  built without a gate refuses every read. One total deadline (15 s) covers the gate, the token, stat, the permit wait, the read and the parse. The
 *  deadline wraps the permit from outside: when it passes, the caller stops waiting but the permit stays held until the read and parse return, so the
 *  shared large-read budget is never over-granted. */
class GcsConnectorDriver(
    val credentialRepo: ConnectorCredentialRepository,
    ownerGate: UserId => Future[Option[Boolean]] = _ => Future.successful(None),
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    totalTimeout: FiniteDuration = GcsConnectorDriver.TotalTimeout,
    rowsPool: WeightedReadPool = SourceRowsPool.shared,
    largeReadGate: LargeReadGate = LargeReadGate.shared,
    caps: Caps = Caps.Default
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[GcsSourceConfig] {

  import GcsConnectorDriver._

  override val metadata: ConnectorMetadata = GcsConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(classOf[GcsConnectorDriver])
  private val InferRows                     = 100
  private val fetcher                       = new GuardedObjectFetch(resolveHost, isBlocked)
  private val systemDefault: Long           = RestResponseReads.maxStrictBytes(system)

  /** Root of the JSON API, ending in `/storage/v1/`. A test points it at a loopback stub. */
  protected def storageBase: String = "https://storage.googleapis.com/storage/v1/"

  /** The decrypted, validated key of `config`'s stored credential, read as `ownerId`. Nothing else is ever consulted. */
  protected def loadKey(config: GcsSourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
    credentialRepo.decryptForUse(config.credentialId, ownerId).map {
      case None       => Left("The stored service-account key is missing; recreate the source")
      case Some(json) => ServiceAccountKey.parse(json)
    }.recover { case _: ConnectorCredentialDecryptionFailed => Left("The stored service-account key could not be decrypted") }

  /** How a Parquet object's child JVM is launched; production uses the default, a forked test JVM supplies its own class path. */
  protected def parquetChild: ParquetChildProcess.Settings = ParquetChildProcess.Settings.Default

  /** Test seam for the real token exchange; production uses google-auth's own transport. */
  protected def tokenTransport: Option[HttpTransportFactory] = None

  protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = tokens.accessToken(key, tokenTransport)

  private def timeoutMessage: String = s"Cloud Storage read did not finish within ${totalTimeout.toSeconds} s"

  /** The full read on one shared deadline. `body` gets the client and the deadline check. A deadline that passes first is the timeout message. */
  private def withClient[A](config: GcsSourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], principal: UserId)(
      body: (ObjectStoreClient, () => Boolean) => Future[Either[String, A]]
  ): Future[Either[String, A]] =
    validateConfig(config) match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        val deadline = totalTimeout.fromNow
        val client   = new GcsObjectStoreClient(storageBase, fetcher, keySource, accessToken, () => deadline.timeLeft)
        val run: Future[Either[String, A]] = Future.unit.flatMap(_ => ownerGate(principal)).flatMap {
          case Some(true)  => body(client, () => deadline.isOverdue())
          case Some(false) => Future.successful(Left(FeatureFlags.GcsSourceOffMessage))
          case None        => Future.successful(Left(UnavailableMessage))
        }.recover { case e =>
          log.warn(s"Cloud Storage read failed: ${e.getClass.getName}")
          Left(FailedMessage)
        }
        val expiry = pattern.after(totalTimeout)(Future.successful(Left(timeoutMessage): Either[String, A]))(system)
        Future.firstCompletedOf(Seq(run, expiry))
    }

  private def location(config: GcsSourceConfig): ObjectLocation = ObjectLocation(config.bucket, config.objectKey)

  /** Up to `want` rows, charged to `account` (the rows pool): the parse layer's rows are cut to `want` and their estimate is charged without waiting. */
  private def readRows(
      config: GcsSourceConfig,
      keySource: () => Future[Either[String, ServiceAccountKey]],
      principal: UserId,
      account: RowsAccount,
      want: Int
  ): Future[Either[String, Vector[JsValue]]] =
    withClient(config, keySource, principal) { (client, ended) =>
      ObjectStorageRead.read(client, location(config), config.format, caps, largeReadGate, systemDefault, ended, timeoutMessage, parquetChild).map(_.flatMap { rows =>
        val kept = rows.take(want)
        if (account != null && !account.charge(RestRowEstimate.bytes(kept))) Left(SourceReadLimits.SourceRowsBusyMessage) else Right(rows.take(want))
      })
    }

  /** The connection test before a source exists, the key from the create request: open and stat only (proves the key, the permission and the object). */
  def testWithKey(config: GcsSourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], caller: UserId): Future[Either[String, Unit]] =
    withClient(config, keySource, caller)((client, _) => ObjectStorageRead.check(client, location(config)))

  /** Schema inference before a source exists (the `/infer` route), the key from the request. */
  def inferSchemaWithKey(config: GcsSourceConfig, keySource: () => Future[Either[String, ServiceAccountKey]], caller: UserId): Future[Either[String, InferredSchema]] =
    RowsUnit.run(null, SourceReadLimits.objectClaimBytes(InferRows), rowsPool) { account =>
      readRows(config, keySource, caller, account, InferRows).map(_.flatMap(SchemaInferenceEngine.inferSchemaFromRows))
    }

  override def testConnection(
      config: GcsSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => testWithKey(config, () => loadKey(config, owner), owner)
    }

  override def inferSchema(
      config: GcsSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => inferSchemaFor(config, owner)
    }

  /** The schema inferred from the object's first 100 rows, the stored key read as `ownerId`. */
  def inferSchemaFor(config: GcsSourceConfig, ownerId: UserId): Future[Either[String, InferredSchema]] =
    inferSchemaWithKey(config, () => loadKey(config, ownerId), ownerId)

  override def fetch(
      config: GcsSourceConfig,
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

  private def ownerOf(ctx: ConnectorResolveContext): Either[String, UserId] = ctx match {
    case ConnectorResolveContext.Owned(user) => Right(user.id)
    case ConnectorResolveContext.Internal    => Left("A Cloud Storage source is read with its owner's key; the owner is required")
  }

  /** The run path's read (`EngineSourceLoadOps`): the rows-pool claim first, then the read. `rows` is the run's unit, or `null` for a standalone unit
   *  on the shared pool. Reads `maxRows + 1` rows so truncation is proven, never guessed. */
  def fetchInUnit(config: GcsSourceConfig, maxRows: Int, ownerId: UserId, rows: RowsHold): Future[Either[String, FetchOutcome]] =
    RowsUnit.run(rows, SourceReadLimits.objectClaimBytes(maxRows + 1), rowsPool) { account =>
      readRows(config, () => loadKey(config, ownerId), ownerId, account, maxRows + 1).map(_.map { r =>
        FetchOutcome(r.take(maxRows), truncated = r.size > maxRows, availableRowCount = None)
      })
    }
}
