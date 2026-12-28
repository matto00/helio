package com.helio.domain.connectors

import com.helio.domain.model.{InferredSchema, TwitchDataset, TwitchSourceConfig, UserId}
import com.helio.services.sources.ContentSourceSupport
import com.helio.services.twitch.{TwitchAccess, TwitchFailure, TwitchHttp, TwitchReply, TwitchTokenProvider}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json.JsValue

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-2257: dependency-free companion: the metadata `ConnectorRegistry` reads. */
object TwitchConnectorDriver {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "twitch",
    displayName = "Twitch",
    supportsIncremental = false,
    authKind = "oauth2",
    transport = ConnectorTransport.Http,
    billedPerRead = false,
    requiredFields = Vector(ConnectorFieldDescriptor(name = "dataset", label = "Data", secret = false))
  )

  /** The deadline of one whole read (gate, lease wait, refresh, validation, retries, request): under Pekko's 20 s request timeout. */
  val TotalTimeout: FiniteDuration = 15.seconds

  private val RequestTimeout: FiniteDuration = 10.seconds
  private val MaxRateRetries                 = 2
  private val MaxRateWait: FiniteDuration    = 5.seconds

  /** The retries one read has used. */
  private final case class Tries(refreshed: Boolean = false, unavailable: Boolean = false, rateRetries: Int = 0, waited: FiniteDuration = Duration.Zero)
}

/** HEL-2257 D7: reads one dataset of the source owner's own channel. The owner's flag is checked first, then the grant. A grant that now belongs to
 *  another Twitch account is refused, so two channels are never mixed in one source. */
class TwitchConnectorDriver(
    tokens: TwitchTokenProvider,
    http: TwitchHttp,
    clientId: String,
    ownerGate: UserId => Future[Option[Boolean]] = _ => Future.successful(None),
    totalTimeout: FiniteDuration = TwitchConnectorDriver.TotalTimeout
)(implicit system: ActorSystem[_])
    extends ConnectorDriver[TwitchSourceConfig] {

  import TwitchConnectorDriver._

  override val metadata: ConnectorMetadata = TwitchConnectorDriver.metadata

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(classOf[TwitchConnectorDriver])

  private type Read = Future[Either[String, Vector[JsValue]]]

  private def stop(message: String): Read = Future.successful(Left(message))

  /** The rows of `config`'s dataset, read with `ownerId`'s grant. The caller is answered by the deadline whatever is still running behind it. */
  def read(config: TwitchSourceConfig, ownerId: UserId): Read = {
    val deadline = totalTimeout.fromNow
    val run: Read = Future.unit
      .flatMap(_ => ownerGate(ownerId))
      .flatMap {
        case Some(true) =>
          TwitchDataset.parse(config.dataset).fold(stop(TwitchMessages.Unreadable)) { dataset =>
            tokens.access(ownerId, deadline).flatMap(withAccess(_, config, dataset, ownerId, deadline, Tries()))
          }
        case Some(false) => stop(TwitchMessages.Off)
        case None        => stop(TwitchMessages.Unavailable)
      }
      .recover { case NonFatal(e) =>
        log.warn("Twitch read failed ({})", e.getClass.getName)
        Left(TwitchMessages.Unavailable)
      }
    val expiry = pattern.after(totalTimeout)(stop(TwitchMessages.Unavailable))(system)
    Future.firstCompletedOf(Seq(run, expiry))
  }

  private def withAccess(
      access: Either[TwitchFailure, TwitchAccess],
      config: TwitchSourceConfig,
      dataset: TwitchDataset,
      ownerId: UserId,
      deadline: Deadline,
      tries: Tries
  ): Read =
    access match {
      case Left(TwitchFailure.NotConnected) => stop(TwitchMessages.NotConnected)
      case Left(TwitchFailure.Reconnect)    => stop(TwitchMessages.Reconnect)
      case Left(TwitchFailure.Unavailable)  => stop(TwitchMessages.Unavailable)
      case Right(a) if a.twitchUserId != config.broadcasterId => stop(TwitchMessages.wrongAccount(config.channel))
      case Right(a)                         => call(a, config, dataset, ownerId, deadline, tries)
    }

  private def call(access: TwitchAccess, config: TwitchSourceConfig, dataset: TwitchDataset, ownerId: UserId, deadline: Deadline, tries: Tries): Read =
    if (deadline.isOverdue()) stop(TwitchMessages.Unavailable)
    else {
      val (path, query) = TwitchReplies.request(dataset, config.broadcasterId)
      val request = HttpRequest(uri = http.apiUri(path, query: _*))
        .addHeader(RawHeader("Client-Id", clientId))
        .addHeader(RawHeader("Authorization", "Bearer " + access.token))
      http.send(dataset.id, request, deadline.timeLeft.min(RequestTimeout)).flatMap { reply =>
        def again(next: Tries, after: FiniteDuration): Read =
          pattern.after(after)(call(access, config, dataset, ownerId, deadline, next))(system)
        reply.status match {
          case 200 => Future.successful(TwitchReplies.rows(dataset, config.channel, reply.body).toRight(TwitchMessages.Unreadable))
          case 401 if !tries.refreshed =>
            tokens.refused(ownerId, access, deadline).flatMap(withAccess(_, config, dataset, ownerId, deadline, tries.copy(refreshed = true)))
          case 429 => rateLimited(reply, tries).fold(stop, { case (next, wait) => again(next, wait) })
          case 503 if !tries.unavailable => again(tries.copy(unavailable = true), 1.second)
          case _                         => stop(TwitchMessages.Unavailable)
        }
      }
    }

  /** Wait until `Ratelimit-Reset` (else 1 s, then 2 s), at most twice and 5 s in all; a longer wait is reported at once. */
  private def rateLimited(reply: TwitchReply, tries: Tries): Either[String, (Tries, FiniteDuration)] = {
    val untilReset = reply.headers.get("ratelimit-reset").flatMap(_.toLongOption).map(at => math.max(0L, at * 1000L - System.currentTimeMillis()).millis)
    val wait       = untilReset.getOrElse((tries.rateRetries + 1).seconds)
    if (tries.rateRetries >= MaxRateRetries || tries.waited + wait > MaxRateWait)
      Left(TwitchMessages.rateLimited(untilReset.map(w => math.max(1L, (w.toMillis + 999L) / 1000L))))
    else Right((tries.copy(rateRetries = tries.rateRetries + 1, waited = tries.waited + wait), wait))
  }

  private def ownerOf(context: ConnectorResolveContext): Either[String, UserId] = context match {
    case ConnectorResolveContext.Owned(user) => Right(user.id)
    case ConnectorResolveContext.Internal    => Left(TwitchMessages.Unavailable)
  }

  override def testConnection(
      config: TwitchSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    ownerOf(resolveContext).fold(e => Future.successful(Left(e)), read(config, _).map(_.map(_ => ())))

  /** The dataset's constant schema, once a first read of it succeeds (so a create reports a failing read as `fetchError`). */
  override def inferSchema(
      config: TwitchSourceConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    ownerOf(resolveContext).fold(e => Future.successful(Left(e)), schemaFor(config, _))

  def schemaFor(config: TwitchSourceConfig, ownerId: UserId): Future[Either[String, InferredSchema]] =
    read(config, ownerId).map(_.flatMap(_ => TwitchDataset.parse(config.dataset).map(_.schema).toRight(TwitchMessages.Unreadable)))

  override def fetch(
      config: TwitchSourceConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      @annotation.unused syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    ownerOf(resolveContext).fold(e => Future.successful(Left(e)), fetchRows(config, maxRows, _))

  def fetchRows(config: TwitchSourceConfig, maxRows: Int, ownerId: UserId): Future[Either[String, FetchOutcome]] =
    read(config, ownerId).map(_.map(rows => FetchOutcome(rows.take(maxRows), rows.size > maxRows, Some(rows.size.toLong))))
}
