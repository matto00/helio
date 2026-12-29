package com.helio.services.sources

import com.helio.api.protocols.sources.{WebhookConfigCodec, WebhookDeliveryResponse}
import com.helio.domain.features.FeatureFlags
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, WebhookAdmission, WebhookCredential, WebhookSigningRecord}
import com.helio.services.auth.{EncryptedPayload, EncryptedSecretBackend, MasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.sources.signing.{FlatBuffer, PresentedSignature, UnverifiedBodyPool, UnverifiedHold, WebhookSignatureScheme}
import org.apache.pekko.util.ByteString
import org.slf4j.LoggerFactory

import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-2271 (design D3): admits and verifies a delivery signed by a service. Until the signature is verified nothing answered depends on the
 *  source, nothing is written, no per-source limit is spent and no shared read capacity is taken. A verified delivery is then stored by
 *  [[WebhookIngestService]] exactly as a token's is. */
final class WebhookSignedIngestService(
    dataSourceRepo: DataSourceRepository,
    featureGate: FeatureGate,
    ingest: WebhookIngestService,
    masterKeys: MasterKeyProvider,
    pool: UnverifiedBodyPool
)(implicit ec: ExecutionContext) {

  import WebhookSignedIngestService._

  private val log     = LoggerFactory.getLogger(classOf[WebhookSignedIngestService])
  private val secrets = new EncryptedSecretBackend(masterKeys)
  private val random  = new SecureRandom()

  /** An encrypted throwaway value, so a source without a secret costs the decrypt one with a secret costs. */
  @volatile private var dummy: Option[EncryptedPayload] = None

  /** The HMAC key of every delivery with no secret to check: nobody can sign for it. */
  private val unknowable: Array[Byte] = randomBytes()

  private def randomBytes(): Array[Byte] = {
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    bytes
  }

  /** What is decided from the request and the server alone, before the body is read, in this order: no usable master key (503), content type
   *  and encoding (415), declared length (413), a signature header that does not parse or whose time is stale (401). */
  def check(
      scheme: WebhookSignatureScheme,
      headerValue: String,
      acceptableType: Boolean,
      declaredLength: Option[Long]
  ): Either[WebhookRefusal, PresentedSignature] =
    if (masterKeys.wrapDataKey(randomBytes()).isLeft) Left(WebhookRefusal.LookupFailed)
    else if (!acceptableType) Left(WebhookRefusal.ContentTypeUnsupported)
    else if (declaredLength.exists(_ > WebhookPayloadReader.MaxBodyBytes)) Left(WebhookRefusal.TooLarge)
    else scheme.present(headerValue, Instant.now()).toRight(WebhookRefusal.Unauthorized)

  /** Reads the body under the unverified limits, verifies it and stores it. `read` fills the buffer it is given within the deadline.
   *  `network` is the client's address key. Every outcome releases what was held. */
  def deliver(
      pathSourceId: String,
      scheme: WebhookSignatureScheme,
      presented: PresentedSignature,
      network: String,
      setupCheck: Boolean,
      read: (FlatBuffer, UnverifiedBodyPool) => Future[Either[WebhookRefusal, ByteString]],
      sent: SentDeliveryId = SentDeliveryId.Header(Nil)
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] =
    pool.admit(network).flatMap {
      case None => Future.successful(Left(WebhookRefusal.Busy))
      case Some(hold) =>
        val buffer = new FlatBuffer(UnverifiedBodyPool.InitialBytes, WebhookPayloadReader.MaxBodyBytes, hold.reserve, hold.unreserve,
          floor = UnverifiedBodyPool.InitialBytes.toLong)
        read(buffer, pool).flatMap {
          case Left(refusal) => Future.successful(Left(refusal))
          case Right(body) =>
            verify(pathSourceId, scheme, presented, body).flatMap {
              case Left(refusal) => Future.successful(Left(refusal))
              case Right(admitted) => afterVerification(admitted, hold, body, setupCheck, sent)
            }
        }.andThen { case _ => hold.release() }
    }

  /** Design D4a, in this order: the sender is known, so its network's slot goes to the next one; the per-source limit, once; then the set-up
   *  check or the owner's byte cap; then the wait for shared capacity. Every exit that does not store releases the whole hold BEFORE its
   *  statement, so a slow database cannot make refused bodies fill the pool. */
  private def afterVerification(
      admitted: WebhookAdmission,
      hold: UnverifiedHold,
      body: ByteString,
      setupCheck: Boolean,
      sent: SentDeliveryId
  ): Future[Either[WebhookRefusal, WebhookDeliveryResponse]] = {
    hold.releaseSlot()
    val release = () => hold.release()
    ingest.countDelivery(admitted) match {
      case Some(limited) =>
        release()
        ingest.refuseVerified(admitted, limited)
      case None if setupCheck =>
        release()
        ingest.answerSetupCheck(admitted)
      case None if !hold.claimFor(admitted.ownerId.value) =>
        release()
        ingest.refuseVerified(admitted, WebhookRefusal.Busy)
      case None =>
        // The body moves to the shared reservation, which is taken before this is called.
        val handOver = () => { release(); Future.successful(Right(body): Either[WebhookRefusal, ByteString]) }
        ingest.storeCounted(admitted, Some(body.length.toLong), handOver, release, sent)
    }
  }

  /** ONE privileged lookup by the path id, then one HMAC. An id that is not one Helio mints is never bound (Pekko decodes `%00`, which
   *  Postgres refuses as an error): the nil id is queried in its place, at the same cost. The owner's flag is asked only once verified. */
  private def verify(
      pathSourceId: String,
      scheme: WebhookSignatureScheme,
      presented: PresentedSignature,
      body: ByteString
  ): Future[Either[WebhookRefusal, WebhookAdmission]] = {
    val lookupId = if (MintedId.matches(pathSourceId)) pathSourceId else NilId
    dataSourceRepo.findWebhookSigningBySourceId(lookupId).flatMap { found =>
      // Whatever was found, the same work: a config is decoded, a secret or the dummy is decrypted, and ONE HMAC runs over the body. The
      // match is computed first and only then combined with the record, so no answer's time says whether there was one.
      val service = WebhookConfigCodec.decode(found.fold("{}")(_.config)).service
      val mine    = found.filter(_ => service.contains(scheme.id))
      val matched = scheme.matches(presented, secretOf(mine), body)
      mine.filter(_ => matched) match {
        case None => Future.successful(Left(WebhookRefusal.Unauthorized))
        case Some(record) =>
          featureGate.decide(FeatureFlags.WebhookSource, record.ownerId).map {
            case Some(true) =>
              Right(WebhookAdmission(record.sourceId, record.ownerId, WebhookCredential.SigningSecret(record.credentialId), record.config))
            case Some(false) => Left(WebhookRefusal.Unauthorized)
            case None        => Left(WebhookRefusal.LookupFailed)
          }
      }
    }.recover { case NonFatal(e) =>
      // The class only: a driver message may quote the statement's parameters.
      log.error(s"Signed webhook lookup failed: ${e.getClass.getName}")
      Left(WebhookRefusal.LookupFailed)
    }
  }

  /** The source's secret, or the unknowable one after the same decrypt work. One row that cannot be decrypted while the key works is the
   *  usual 401 (a 503 would say the source exists), and is logged. */
  private def secretOf(record: Option[WebhookSigningRecord]): Array[Byte] =
    record match {
      case Some(r) =>
        secrets.decrypt(r.secret) match {
          case Right(value) => value.getBytes(UTF_8)
          case Left(error) =>
            log.error(s"The signing secret of webhook source ${r.sourceId.value} cannot be decrypted: $error")
            // The failed attempt may have done no cipher work at all (an unknown key id), so the dummy's is done too.
            decryptDummy()
            unknowable
        }
      case None =>
        decryptDummy()
        unknowable
    }

  private def decryptDummy(): Unit = {
    if (dummy.isEmpty) dummy = secrets.encrypt(Base64.getEncoder.encodeToString(randomBytes())).toOption
    dummy.foreach(secrets.decrypt)
  }
}

object WebhookSignedIngestService {
  private val MintedId = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}".r
  private val NilId    = "00000000-0000-0000-0000-000000000000"
}
