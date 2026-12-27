package com.helio.services.sources

import com.helio.api.protocols.sources.{WebhookConfigCodec, WebhookDeliveryResponse}
import com.helio.domain.connectors.ReadReservations
import com.helio.domain.engine.JsonFlattener
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{DataSourceId, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, WebhookAdmission, WebhookDelivery, WebhookStoreResult}
import com.helio.services.features.FeatureGate
import com.helio.services.ratelimit.{InMemoryRateLimiter, RateLimitResult}
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** A refused delivery. `message` is fixed text; `retryAfterSeconds` is set on every 429 and 503. */
final case class WebhookRefusal(status: Int, message: String, retryAfterSeconds: Option[Long] = None)

object WebhookRefusal {
  /** The ONE answer to every delivery whose token is not accepted. */
  val Unauthorized: WebhookRefusal = WebhookRefusal(401, "Unauthorized")

  private val RetrySeconds = 10L

  val LookupFailed: WebhookRefusal  = WebhookRefusal(503, "The delivery could not be checked; try again shortly", Some(RetrySeconds))
  val Busy: WebhookRefusal          = WebhookRefusal(503, "The server is busy; try again shortly", Some(RetrySeconds))
  val StoreFailed: WebhookRefusal   = WebhookRefusal(503, "The delivery could not be stored; try again shortly", Some(RetrySeconds))
  val ContentTypeUnsupported: WebhookRefusal =
    WebhookRefusal(415, "Send the body as application/json, without a content encoding")
  val TooLarge: WebhookRefusal   = WebhookRefusal(413, "A delivery may be at most 2 MiB")
  val ReadTimeout: WebhookRefusal = WebhookRefusal(408, "The body was not received within 10 seconds")
  val ReadFailed: WebhookRefusal  = WebhookRefusal(400, "The body could not be read")

  def rateLimited(retryAfterSeconds: Long): WebhookRefusal =
    WebhookRefusal(429, "Too many deliveries to this source; try again later", Some(retryAfterSeconds))

  def of(r: WebhookPayloadReader.Rejection): WebhookRefusal = WebhookRefusal(r.status, r.message)
}

/** HEL-604: admits and stores one delivery. The order is fixed: the token (one lookup by hash), then everything that costs, and nothing before
 *  the token tells a caller anything. */
final class WebhookIngestService(
    dataSourceRepo: DataSourceRepository,
    featureGate: FeatureGate,
    settings: WebhookIngestSettings
)(implicit ec: ExecutionContext) {

  import WebhookIngestService._

  private val log     = LoggerFactory.getLogger(classOf[WebhookIngestService])
  private val perSource = new InMemoryRateLimiter()

  /** The lookup is by the hash of the presented token only; the path id is compared, never queried. A token that cannot be one of ours costs
   *  the same one lookup, of a fixed hash. A failed lookup, or an unreadable tier, is 503: many senders treat 401 as permanent. */
  def admit(pathSourceId: String, authorization: Option[String]): Future[Either[WebhookRefusal, WebhookAdmission]] = {
    val token = authorization.flatMap(bearerToken).filter(_.startsWith(TokenPrefix))
    val hash  = token.fold(DummyHash)(TokenHashing.sha256Hex)
    dataSourceRepo.findWebhookByTokenHash(hash).flatMap {
      case Some(found) if token.isDefined && constantTimeEquals(found.tokenHash, hash) && constantTimeEquals(found.sourceId.value, pathSourceId) =>
        featureGate.decide(FeatureFlags.WebhookSource, found.ownerId).map {
          case Some(true)  => Right(found)
          case Some(false) => Left(WebhookRefusal.Unauthorized)
          case None        => Left(WebhookRefusal.LookupFailed)
        }
      case _ => Future.successful(Left(WebhookRefusal.Unauthorized))
    }.recover { case NonFatal(e) =>
      // The class only: a driver message may quote the statement's parameters.
      log.error(s"Webhook admission lookup failed: ${e.getClass.getName}")
      Left(WebhookRefusal.LookupFailed)
    }
  }

  /** Stores an admitted delivery. `body` is called at most once, and only after the type, rate, declared length and capacity checks. */
  def deliver(
      admitted: WebhookAdmission,
      acceptableType: Boolean,
      declaredLength: Option[Long],
      body: () => Future[Either[WebhookRefusal, ByteString]]
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    if (!acceptableType) refused(WebhookRefusal.ContentTypeUnsupported)
    else
      perSource.tryAcquire(admitted.sourceId.value, settings.deliveriesPerMinute, WebhookIngestSettings.PerSourceWindowSeconds) match {
        case RateLimitResult.Exceeded(after) => refused(WebhookRefusal.rateLimited(after))
        case RateLimitResult.Allowed if declaredLength.exists(_ > WebhookPayloadReader.MaxBodyBytes) => refused(WebhookRefusal.TooLarge)
        case RateLimitResult.Allowed => held(admitted, declaredLength, body)
      }

  /** The body, then its parse, are held under the instance's default-read pools, as principal `webhook:<owner>` so pushes never take the
   *  owner's REST slots. Every outcome releases what it holds. */
  private def held(
      admitted: WebhookAdmission,
      declaredLength: Option[Long],
      body: () => Future[Either[WebhookRefusal, ByteString]]
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] = {
    val reads = ReadReservations(settings.readPools)
    reads.principal = s"webhook:${admitted.ownerId.value}"
    val deadline = WebhookIngestSettings.CapacityWait.fromNow
    reads.begin(WebhookPayloadReader.MaxBodyBytes.toLong, () => Some(deadline.timeLeft)).flatMap {
      case Left(_) => refused(WebhookRefusal.Busy)
      case Right(hold) =>
        // What is left of the wait after the slot and body reservations is the parse's; reading the body is not waiting for capacity.
        val left = deadline.timeLeft max Duration.Zero
        hold.shrinkBody(declaredLength)
        body().flatMap {
          case Left(refusal) => refused(refusal)
          case Right(bytes) =>
            val estimate = WebhookPayloadReader.estimate(bytes)
            if (estimate > hold.budgetBytes) refused(WebhookRefusal.of(WebhookPayloadReader.TooDense))
            else {
              val parseDeadline = left.fromNow
              hold.toParse(estimate, () => Some(parseDeadline.timeLeft)).flatMap {
                case false => refused(WebhookRefusal.Busy)
                case true  => parseAndStore(admitted, bytes)
              }
            }
        }.transform { outcome => hold.releaseAll(); outcome }
    }.transform { outcome => reads.finish(); outcome }
  }

  private def parseAndStore(admitted: WebhookAdmission, bytes: ByteString): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    attempt(admitted, bytes, 1).recover { case NonFatal(e) =>
      log.error(s"Webhook delivery write failed for source ${admitted.sourceId.value}: ${e.getClass.getName}")
      Left(WebhookRefusal.StoreFailed)
    }

  /** HEL-606 D3: parses under the mode and paths the source has now, then writes only if they still hold under the source lock. A change in
   *  between parses the held body again, under the same reservation. */
  private def attempt(admitted: WebhookAdmission, bytes: ByteString, tries: Int): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    dataSourceRepo.webhookPlan(admitted.ownerId, admitted.sourceId).flatMap {
      case None => refused(WebhookRefusal.Unauthorized)
      case Some(plan) =>
        val selector = WebhookConfigCodec.decode(admitted.config).rootSelector
        val parsed =
          if (plan.incremental) WebhookPayloadReader.readIncremental(bytes, selector, JsonFlattener.KnownPaths(plan.structPaths, plan.mapPaths))
          else WebhookPayloadReader.read(bytes, selector)
        parsed match {
          case Left(rejection) => refused(WebhookRefusal.of(rejection))
          case Right(payload) =>
            val receivedAt = Instant.now().truncatedTo(ChronoUnit.MICROS)
            val delivery = WebhookDelivery(payload.rows, payload.rowCount, payload.byteCount, payload.schema, receivedAt,
              incremental = payload.incremental)
            settings.beforeDeliveryWrite(admitted.sourceId)
            dataSourceRepo.storeWebhookDelivery(admitted.ownerId, admitted.sourceId, admitted.tokenHash, delivery, plan).flatMap {
              case WebhookStoreResult.Stored(storedPayload) =>
                log.info(s"Webhook delivery stored: source=${admitted.sourceId.value} rows=${payload.rowCount} bytes=${payload.byteCount}")
                if (storedPayload) committed(admitted.sourceId, admitted.ownerId, delivery.id)
                Future.successful(Right(WebhookDeliveryResponse(payload.rowCount, receivedAt.toString)))
              case WebhookStoreResult.TokenGone        => refused(WebhookRefusal.Unauthorized)
              case WebhookStoreResult.Refused(message) => refused(WebhookRefusal(422, message))
              case WebhookStoreResult.Changed =>
                if (tries < MaxParseTries) attempt(admitted, bytes, tries + 1) else refused(WebhookRefusal.Busy)
            }
        }
    }

  private def committed(sourceId: DataSourceId, ownerId: UserId, payloadId: UUID): Unit =
    try settings.afterDeliveryCommitted(sourceId, ownerId, payloadId)
    catch { case NonFatal(e) => log.error(s"After-delivery step failed for source ${sourceId.value}: ${e.getClass.getName}") }

  private def refused(r: WebhookRefusal): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] = Future.successful(Left(r))
}

object WebhookIngestService {

  /** Distinct from every other Helio credential; `AuthDirectives` resolves only `helio_pat_`, so this token is anonymous on other routes. */
  val TokenPrefix = "helio_whk_"

  /** HEL-606: how often a delivery is parsed again because the source's mode or paths changed under it, before it is answered busy. */
  private[sources] val MaxParseTries = 3

  private val DummyHash: String = TokenHashing.sha256Hex("no-webhook-token")

  /** `Bearer <token>`, scheme case ignored; anything else is no token. */
  private def bearerToken(header: String): Option[String] =
    header.split(" ", 2) match {
      case Array(scheme, value) if scheme.equalsIgnoreCase("Bearer") => Some(value.trim).filter(_.nonEmpty)
      case _                                                        => None
    }

  private def constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8))
}
