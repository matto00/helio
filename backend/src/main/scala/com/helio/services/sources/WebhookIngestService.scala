package com.helio.services.sources

import com.helio.api.protocols.sources.{WebhookConfigCodec, WebhookDeliveryResponse}
import com.helio.domain.connectors.{PageHold, ReadReservations}
import com.helio.domain.engine.JsonFlattener
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{DataSourceId, RowKeep, RowKey, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, WebhookAdmission, WebhookCredential, WebhookDelivery, WebhookStoreResult}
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
  /** HEL-2271: the shorter deadline of a body read before its sender is known. */
  val SignedReadTimeout: WebhookRefusal = WebhookRefusal(408, "The body was not received within 5 seconds")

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
  /** HEL-2271: one `429` note per signing secret (so per source, and a replaced secret starts clean) and minute. The statement keeps its own
   *  condition for a second instance. */
  private val limitNotes       = new InMemoryRateLimiter()
  private val LimitNoteSeconds = 60

  /** The lookup is by the hash of the presented token only; the path id is compared, never queried. A token that cannot be one of ours costs
   *  the same one lookup, of a fixed hash. A failed lookup, or an unreadable tier, is 503: many senders treat 401 as permanent. */
  def admit(pathSourceId: String, authorization: Option[String]): Future[Either[WebhookRefusal, WebhookAdmission]] = {
    val token = authorization.flatMap(bearerToken).filter(_.startsWith(TokenPrefix))
    val hash  = token.fold(DummyHash)(TokenHashing.sha256Hex)
    dataSourceRepo.findWebhookByTokenHash(hash).flatMap {
      case Some(found @ WebhookAdmission(sourceId, _, WebhookCredential.IngestToken(stored), _))
          if token.isDefined && constantTimeEquals(stored, hash) && constantTimeEquals(sourceId.value, pathSourceId) =>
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

  /** Stores a token's admitted delivery. `body` is called at most once, and only after the type, rate, declared length and capacity checks. */
  def deliver(
      admitted: WebhookAdmission,
      acceptableType: Boolean,
      declaredLength: Option[Long],
      body: () => Future[Either[WebhookRefusal, ByteString]],
      sent: SentDeliveryId
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    if (!acceptableType) refused(WebhookRefusal.ContentTypeUnsupported)
    else countDelivery(admitted).fold(storeCounted(admitted, declaredLength, body, sent = sent))(refused)

  /** Counts one delivery against its source's limit: `Some` is the refusal. Once per delivery, and first after the sender is known. */
  def countDelivery(admitted: WebhookAdmission): Option[WebhookRefusal] =
    perSource.tryAcquire(admitted.sourceId.value, settings.deliveriesPerMinute, WebhookIngestSettings.PerSourceWindowSeconds) match {
      case RateLimitResult.Exceeded(after) => Some(WebhookRefusal.rateLimited(after))
      case RateLimitResult.Allowed         => None
    }

  /** Stores a delivery already counted by [[countDelivery]]. `release` gives back what the caller still holds for the body (HEL-2271, design
   *  D4a); it is called before any note is written, so nothing is held while the database is waited on. */
  def storeCounted(
      admitted: WebhookAdmission,
      declaredLength: Option[Long],
      body: () => Future[Either[WebhookRefusal, ByteString]],
      release: () => Unit = () => (),
      sent: SentDeliveryId = SentDeliveryId.Header(Nil)
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] = {
    val outcome =
      if (declaredLength.exists(_ > WebhookPayloadReader.MaxBodyBytes)) refused(WebhookRefusal.TooLarge)
      else held(admitted, declaredLength, body, sent)
    outcome.flatMap { answered => release(); noted(admitted, answered) }
  }

  /** HEL-2271 (design D4a): refuses a VERIFIED delivery before it is stored, recorded for the owner as any other refusal of one. The caller
   *  has released everything it held. */
  def refuseVerified(admitted: WebhookAdmission, refusal: WebhookRefusal): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    noted(admitted, Left(refusal))

  /** HEL-2271: a verified set-up check writes its own result only; a secret replaced since the check is the 401. */
  def answerSetupCheck(admitted: WebhookAdmission): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    admitted.credential match {
      case WebhookCredential.SigningSecret(credentialId) =>
        val at = Instant.now().truncatedTo(ChronoUnit.MICROS)
        dataSourceRepo.noteWebhookSetupCheck(admitted.ownerId, admitted.sourceId, credentialId, at).map {
          case true  => Right(WebhookDeliveryResponse(0, at.toString)): Either[WebhookRefusal, WebhookDeliveryResponse]
          case false => Left(WebhookRefusal.Unauthorized)
        }.recover { case NonFatal(e) =>
          log.error(s"Webhook set-up check write failed for source ${admitted.sourceId.value}: ${e.getClass.getName}")
          Left(WebhookRefusal.StoreFailed)
        }
      case _ => refused(WebhookRefusal.Unauthorized)
    }

  /** HEL-2271 (design D7): what a VERIFIED signed delivery was refused for is kept for the owner: the content or capacity reason, and apart
   *  from it the time of a per-source limit refusal. A failing database (503) is not noted, and a failed note never changes the answer. */
  private def noted(
      admitted: WebhookAdmission,
      outcome: Either[WebhookRefusal, WebhookDeliveryResponse]
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] = {
    def at = Instant.now().truncatedTo(ChronoUnit.MICROS)
    val note = (admitted.credential, outcome) match {
      // D4a: decided here, so that past the first 429 in a minute no statement is sent (a conditional UPDATE is still a round trip).
      case (WebhookCredential.SigningSecret(credentialId), Left(r))
          if r.status == 429 && limitNotes.tryAcquire(credentialId.toString, 1, LimitNoteSeconds) == RateLimitResult.Allowed =>
        dataSourceRepo.noteWebhookLimited(admitted.ownerId, admitted.sourceId, credentialId, at)
      case (WebhookCredential.SigningSecret(credentialId), Left(r)) if r.status == 400 || r.status == 422 || r == WebhookRefusal.Busy =>
        dataSourceRepo.noteWebhookRefusal(admitted.ownerId, admitted.sourceId, credentialId, r.message, at)
      case _ => Future.unit
    }
    note.recover { case NonFatal(e) =>
      log.error(s"Webhook result note failed for source ${admitted.sourceId.value}: ${e.getClass.getName}")
    }.map(_ => outcome)
  }

  /** The body, then its parse, are held under the instance's default-read pools, as principal `webhook:<owner>` so pushes never take the
   *  owner's REST slots. Every outcome releases what it holds. */
  private def held(
      admitted: WebhookAdmission,
      declaredLength: Option[Long],
      body: () => Future[Either[WebhookRefusal, ByteString]],
      sent: SentDeliveryId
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
              // HEL-609 D6: a source that keeps the newest row rewrites stored deliveries under the lock; the floor covers that.
              val config   = WebhookConfigCodec.decode(admitted.config)
              val reserved = new Reserved(hold, if (keepsNewest(config.rowKey)) estimate max rewriteFloor else estimate)
              hold.toParse(reserved.bytes, () => Some(parseDeadline.timeLeft)).flatMap {
                case false => refused(WebhookRefusal.Busy)
                case true  => parseAndStore(admitted, bytes, sent, reserved)
              }
            }
        }.transform { outcome => hold.releaseAll(); outcome }
    }.transform { outcome => reads.finish(); outcome }
  }

  private def keepsNewest(key: Option[RowKey]): Boolean = key.exists(_.keep == RowKeep.Last)

  private def rewriteFloor: Long = RewriteFloorBytes min settings.readPools.parse.capacity

  private def parseAndStore(admitted: WebhookAdmission, bytes: ByteString, sent: SentDeliveryId, reserved: Reserved): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    attempt(admitted, bytes, sent, reserved, 1).recover { case NonFatal(e) =>
      log.error(s"Webhook delivery write failed for source ${admitted.sourceId.value}: ${e.getClass.getName}")
      Left(WebhookRefusal.StoreFailed)
    }

  /** HEL-606 D3: parses under the mode and paths the source has now, then writes only if they still hold under the source lock. A change in
   *  between parses the held body again, under the same reservation. */
  private def attempt(admitted: WebhookAdmission, bytes: ByteString, sent: SentDeliveryId, reserved: Reserved, tries: Int): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    dataSourceRepo.webhookPlan(admitted.ownerId, admitted.sourceId).flatMap {
      case None => refused(WebhookRefusal.Unauthorized)
      // Set since admission: the difference is claimed without waiting, or the delivery is busy. `releaseAll` gives it back.
      case Some(plan) if plan.incremental && keepsNewest(plan.rowKey) && !reserved.atLeast(rewriteFloor) => refused(WebhookRefusal.Busy)
      case Some(plan) =>
        val selector = WebhookConfigCodec.decode(admitted.config).rootSelector
        val parsed =
          if (plan.incremental) WebhookPayloadReader.readIncremental(bytes, selector, JsonFlattener.KnownPaths(plan.structPaths, plan.mapPaths),
            plan.rowKey.map(k => admitted.sourceId.value -> k.columns))
          else WebhookPayloadReader.read(bytes, selector)
        parsed match {
          case Left(rejection) => refused(WebhookRefusal.of(rejection))
          case Right(payload) =>
            val receivedAt = Instant.now().truncatedTo(ChronoUnit.MICROS)
            val delivery = WebhookDelivery(payload.rows, payload.rowCount, payload.byteCount, payload.schema, receivedAt,
              incremental = payload.incremental,
              deliveryIdHash = if (plan.skipRepeats) SentDeliveryId.hash(admitted.sourceId.value, sent, payload.bodyId) else None)
            settings.beforeDeliveryWrite(admitted.sourceId)
            // HEL-2271: the credential (token or signing secret) that admitted the delivery is re-checked under the lock, on every try.
            dataSourceRepo.storeWebhookDelivery(admitted.ownerId, admitted.sourceId, admitted.credential, delivery, plan).flatMap {
              case WebhookStoreResult.Stored(storedPayload) =>
                log.info(s"Webhook delivery stored: source=${admitted.sourceId.value} rows=${payload.rowCount} bytes=${payload.byteCount}")
                if (storedPayload) committed(admitted.sourceId, admitted.ownerId, delivery.id)
                Future.successful(Right(WebhookDeliveryResponse(payload.rowCount, receivedAt.toString)))
              case WebhookStoreResult.TokenGone        => refused(WebhookRefusal.Unauthorized)
              case WebhookStoreResult.Refused(message) => refused(WebhookRefusal(422, message))
              case WebhookStoreResult.Changed =>
                if (tries < MaxParseTries) attempt(admitted, bytes, sent, reserved, tries + 1) else refused(WebhookRefusal.Busy)
            }
        }
    }

  /** The parse reservation of one delivery, which may grow to the rewrite floor after it was taken. */
  private final class Reserved(hold: PageHold, var bytes: Long) {
    def atLeast(floor: Long): Boolean =
      bytes >= floor || {
        val added = hold.tryAdd(floor - bytes)
        if (added) bytes = floor
        added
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

  /** HEL-609 D6: the least a delivery to a source that keeps the newest row reserves of the parse pool, so that the rewrites under the lock
   *  are covered. At least 1.25 times the highest live heap measured for one write (38.5 MiB), rounded up to 8 MiB. */
  private[sources] val RewriteFloorBytes: Long = 56L * 1024 * 1024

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
