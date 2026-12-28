package com.helio.domain.connectors

import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{InferredSchema, S3SourceConfig, UserId}
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialDecryptionFailed, ConnectorCredentialRepository}
import com.helio.services.sources.ContentSourceSupport
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.ParquetChildProcess
import org.apache.pekko.actor.typed.ActorSystem

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-568: dependency-free companion: the metadata `ConnectorRegistry` reads and the pure checks and messages. */
object S3ConnectorDriver {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "s3",
    displayName = "Amazon S3",
    supportsIncremental = false,
    authKind = "access_key",
    transport = ConnectorTransport.ObjectStorage,
    billedPerRead = false,
    requiredFields = Vector(
      ConnectorFieldDescriptor(name = "bucket", label = "Bucket", secret = false),
      ConnectorFieldDescriptor(name = "objectKey", label = "Object path", secret = false),
      ConnectorFieldDescriptor(name = "region", label = "Region", secret = false),
      ConnectorFieldDescriptor(name = "accessKeyId", label = "Access key ID", secret = true),
      ConnectorFieldDescriptor(name = "secretAccessKey", label = "Secret access key", secret = true)
    )
  )

  val KeyMissingMessage: String       = "The stored S3 access key is missing; recreate the source"
  val KeyUndecryptableMessage: String = "The stored S3 access key could not be decrypted"
  val UnavailableMessage: String      = "Amazon S3 is not available for this source right now"
  val FailedMessage: String           = "Amazon S3 read failed"
  /** The total deadline of one read: under Pekko's 20 s request timeout, so a slow create still answers with the fetch-error envelope. */
  val TotalTimeout: FiniteDuration = 15.seconds

  private val Ipv4Shape = "[0-9]{1,3}(\\.[0-9]{1,3}){3}".r

  /** S3 bucket naming: 3 to 63 characters of lowercase letters, digits, `.` and `-`, starting and ending with a letter or digit, no `..`, and not
   *  shaped like an IPv4 address. */
  def validBucket(name: String): Boolean =
    name.length >= 3 && name.length <= 63 && name.matches("[a-z0-9][a-z0-9.-]*[a-z0-9]") && !name.contains("..") && Ipv4Shape.pattern.matcher(name).matches() == false

  /** A region id: 1 to 32 characters of lowercase letters, digits and `-` (R2's `auto` included). */
  def validRegion(region: String): Boolean = region.nonEmpty && region.length <= 32 && region.matches("[a-z0-9-]+")

  /** The object key: non-empty, at most 1,024 UTF-8 bytes, and no `.` or `..` path segment (S3-compatible stores disagree about them, and a client
   *  that normalises them would sign one path and send another). */
  def validKey(key: String): Boolean =
    key.nonEmpty && key.getBytes(StandardCharsets.UTF_8).length <= 1024 && !key.split("/", -1).exists(s => s == "." || s == "..")

  /** HEL-583: whether `validKey`'s path-segment rule applies to `objectKey` itself: only when it names one object (a prefix or pattern is sent as a
   *  query parameter, and each matching key is checked after listing). */
  private def readableAsGiven(config: S3SourceConfig): Boolean = config.objectMatch.isDefined || validKey(config.objectKey)

  /** The endpoint as it is stored: `https://host[:port]`, the host lowercased and a default `:443` dropped, so the signed host is the host sent.
   *  Anything but an https URL with a host and nothing else is refused, with a message that quotes none of the input. */
  def validateEndpoint(raw: String): Either[String, String] =
    S3ObjectStoreClient.authority(raw.trim, requireHttps = true).map { case (scheme, host) => s"$scheme://$host" }

  /** Create-time and read-time shape check, before any request: bucket, object key, region, endpoint and format. Input-free messages. */
  def validateConfig(config: S3SourceConfig): Either[String, Unit] =
    if (!validBucket(config.bucket)) Left("Invalid bucket name: use lowercase letters, digits, '-' and '.', starting and ending with a letter or digit (3 to 63 characters)")
    else if (config.objectKey.isEmpty) Left("The object path is required")
    else if (config.objectKey.getBytes(StandardCharsets.UTF_8).length > 1024) Left("The object path is longer than 1,024 bytes")
    else if (!readableAsGiven(config)) Left("The object path must not contain a '.' or '..' segment")
    else if (!validRegion(config.region)) Left("Invalid region: use lowercase letters, digits and '-' (for example us-east-1)")
    else
      config.endpoint.fold[Either[String, Unit]](Right(()))(e => validateEndpoint(e).map(_ => ()))
        .flatMap(_ => ObjectRefreshMode.validate(config.refreshMode, config.objectMatch))
        .flatMap(_ => ObjectMatch.validateFormat(config.objectMatch, config.format, config.objectKey))
}

/** HEL-568: reads one object of a user's own S3 (or S3-compatible) bucket with the access key stored for the source, on the `object_storage`
 *  transport. The vendor-neutral work (owner gate, deadline, permit, rows pool, format, size cap, parse) is [[ObjectStorageDriverCore]] and
 *  [[ObjectStorageRead]]; the S3 requests are [[S3ObjectStoreClient]] over the egress-guarded [[GuardedObjectFetch]].
 *
 *  OWNER RULING (2026-12-23): ONLY the user's own key is ever used. This class never reads the process environment, a credentials file, a metadata
 *  endpoint or the uploads backend's credentials: the key comes from `loadKey` (the stored, decrypted key of this source, read as its owner) and a
 *  missing, undecryptable or malformed key ends the read with a curated message and no request. `S3NoAmbientCredentialsSpec` proves it with ambient
 *  credentials present and observable, and scans this file for the names that would do otherwise. */
class S3ConnectorDriver(
    val credentialRepo: ConnectorCredentialRepository,
    ownerGate: UserId => Future[Option[Boolean]] = _ => Future.successful(None),
    resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
    isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
    totalTimeout: FiniteDuration = S3ConnectorDriver.TotalTimeout,
    rowsPool: WeightedReadPool = SourceRowsPool.shared,
    largeReadGate: LargeReadGate = LargeReadGate.shared,
    caps: Caps = Caps.Default
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[S3SourceConfig] {

  import S3ConnectorDriver._

  override val metadata: ConnectorMetadata = S3ConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private val fetcher                       = new GuardedObjectFetch(resolveHost, isBlocked)
  private val core = new ObjectStorageDriverCore(
    ownerGate, FeatureFlags.S3SourceOffMessage, UnavailableMessage, FailedMessage, "Amazon S3", totalTimeout, rowsPool, largeReadGate, caps,
    () => parquetChild, classOf[S3ConnectorDriver]
  )

  /** A path-style base that replaces the config's endpoint and the AWS regional one. A test points it at a loopback stub; production leaves it `None`. */
  protected def endpointBase: Option[String] = None

  /** The signing clock. */
  protected def now(): Instant = Instant.now()

  /** The decrypted, validated key of `config`'s stored credential, read as `ownerId`. Nothing else is ever consulted. */
  protected def loadKey(config: S3SourceConfig, ownerId: UserId): Future[Either[String, S3AccessKey]] =
    credentialRepo.decryptForUse(config.credentialId, ownerId).map {
      case None       => Left(KeyMissingMessage)
      case Some(json) => S3AccessKey.parse(json)
    }.recover { case _: ConnectorCredentialDecryptionFailed => Left(KeyUndecryptableMessage) }

  /** How a Parquet object's child JVM is launched; production uses the default, a forked test JVM supplies its own class path. */
  protected def parquetChild: ParquetChildProcess.Settings = ParquetChildProcess.Settings.Default

  /** What one read of `config` needs: its location and format, the config's shape check, and a client over the key `keySource` yields. */
  private def plan(config: S3SourceConfig, keySource: () => Future[Either[String, S3AccessKey]]): ObjectReadPlan =
    ObjectReadPlan(
      ObjectLocation(config.bucket, config.objectKey),
      config.format,
      validateConfig(config),
      timeLeft => new S3ObjectStoreClient(endpointBase.orElse(config.endpoint), config.region, fetcher, keySource, timeLeft, () => now()),
      objectMatch = ObjectMatch.parse(config.objectMatch).toOption.flatten,
      rowCap = config.rowCap,
      listRefused = MultiObjectMessages.S3ListRefused,
      keyReadable = validKey,
      // An unknown value never gets this far: `validation` above refuses it before any request.
      refreshMode = ObjectRefreshMode.parse(config.refreshMode).getOrElse(ObjectRefreshMode.Same)
    )

  /** The connection test before a source exists, the key from the create request: open and HEAD only (proves the key, the permission and the object). */
  def testWithKey(config: S3SourceConfig, keySource: () => Future[Either[String, S3AccessKey]], caller: UserId): Future[Either[String, Unit]] =
    core.test(plan(config, keySource), caller)

  /** Schema inference before a source exists (the `/infer` route), the key from the request. */
  def inferSchemaWithKey(config: S3SourceConfig, keySource: () => Future[Either[String, S3AccessKey]], caller: UserId): Future[Either[String, InferredSchema]] =
    core.inferSchema(plan(config, keySource), caller)

  override def testConnection(
      config: S3SourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => testWithKey(config, () => loadKey(config, owner), owner)
    }

  override def inferSchema(
      config: S3SourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    ownerOf(resolveContext) match {
      case Left(err)    => Future.successful(Left(err))
      case Right(owner) => inferSchemaFor(config, owner)
    }

  /** The schema inferred from the rows a run reads (the row cap), the stored key read as `ownerId`. */
  def inferSchemaFor(config: S3SourceConfig, ownerId: UserId): Future[Either[String, InferredSchema]] =
    inferSchemaWithKey(config, () => loadKey(config, ownerId), ownerId)

  override def fetch(
      config: S3SourceConfig,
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
    case ConnectorResolveContext.Internal    => Left("An S3 source is read with its owner's key; the owner is required")
  }

  /** The rows of a source preview, the stored key read as `ownerId` ([[ObjectStorageDriverCore.preview]]). */
  def preview(config: S3SourceConfig, ownerId: UserId): Future[Either[String, FetchOutcome]] =
    core.preview(plan(config, () => loadKey(config, ownerId)), ownerId)

  /** The run path's read (`EngineSourceLoadOps`): the rows-pool claim first, then the read. `rows` is the run's unit, or `null` for a standalone unit
   *  on the shared pool. Reads `maxRows + 1` rows so truncation is proven, never guessed. */
  def fetchInUnit(config: S3SourceConfig, maxRows: Int, ownerId: UserId, rows: RowsHold): Future[Either[String, FetchOutcome]] =
    core.fetchInUnit(plan(config, () => loadKey(config, ownerId)), maxRows, ownerId, rows)
}
