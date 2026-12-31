package com.helio.services.sources

import com.helio.api.protocols.sources.{WebhookDedupeResponse, WebhookLastDeliveryResponse, WebhookLastResultResponse, WebhookStoredRowsResponse,
  WebhookTokenCreatedResponse, WebhookTokenStatusResponse}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, WebhookSource}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import spray.json.JsObject

import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import scala.concurrent.{ExecutionContext, Future}

/** HEL-604: a webhook source's ingest token. One per source; only its SHA-256 is stored and only the create answers its value. Creating and
 *  revoking take a session: a personal access token must not mint a credential that outlives it. */
final class WebhookIngestTokenService(
    dataSourceRepo: DataSourceRepository,
    featureGate: FeatureGate,
    auditService: AuditService = null
)(implicit ec: ExecutionContext) {

  private val random = new SecureRandom()

  private val SessionRequired = ServiceError.Forbidden("This needs a signed-in session, not an access token")
  private val notFound        = ServiceError.NotFound("Data source not found")
  private val TakesSecret     = ServiceError.BadRequest("This source takes a signing secret, not an ingest token")

  private def audit(action: String, id: DataSourceId, user: AuthenticatedUser): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "data_source", Some(id.value), JsObject.empty)

  private def owned[A](id: DataSourceId, user: AuthenticatedUser)(body: WebhookSource => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case Some(source: WebhookSource) => body(source)
      case _                           => Future.successful(Left(notFound))
    }

  /** HEL-2271: an owned source that takes a token; one of a signing service takes a secret instead. */
  private def tokenSource[A](id: DataSourceId, user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    owned(id, user) { source =>
      if (source.config.service.isDefined) Future.successful(Left(TakesSecret)) else body
    }

  private def newToken(): String = {
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    WebhookIngestService.TokenPrefix + Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  def create(id: DataSourceId, user: AuthenticatedUser, sessionTokenHash: Option[String]): Future[Either[ServiceError, WebhookTokenCreatedResponse]] =
    if (user.tokenId.isDefined) Future.successful(Left(SessionRequired))
    else
      featureGate.require(FeatureFlags.WebhookSource, user.id, AuthRefusal.WebhookSourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(()) =>
          tokenSource(id, user) {
            val token = newToken()
            val now   = Instant.now().truncatedTo(ChronoUnit.MICROS)
            sessionTokenHash
              .fold(Future.successful(Option(false)))(session =>
                dataSourceRepo.upsertWebhookTokenIfSessionAlive(user, id, TokenHashing.sha256Hex(token), session, now))
              .map {
                // The session ended (a password reset) between authentication and the write: no token was stored.
                case Some(false) => Left(ServiceError.Unauthorized("Unauthorized"))
                // Deleted between the ownership check and the write: the same answer as for a source that was never there.
                case None => Left(notFound)
                case Some(true) =>
                  audit("data_source.ingest_token.create", id, user)
                  Right(WebhookTokenCreatedResponse(token, now.toString))
              }
          }
      }

  /** The state of either kind of credential: a signed source's (HEL-2271) also says what became of its last verified delivery. */
  def status(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, WebhookTokenStatusResponse]] =
    owned(id, user) { source =>
      dataSourceRepo.webhookTokenStatus(user, id).flatMap { case (token, delivery, stored) =>
        val lastDelivery = delivery.map(d => WebhookLastDeliveryResponse(d.receivedAt.toString, d.rowCount))
        val rows = WebhookStoredRowsResponse(stored.rowCount, stored.byteCount, stored.droppedRows, stored.lastDroppedAt.map(_.toString))
        // HEL-609 D11: sent while a setting is on, and afterwards while a delivery that added nothing is on record.
        val counts = stored.dedupe
        // HEL-2320: `unseen` is read with its own config, so a key set since `source` was read is answered too.
        val unseen = Option.when(stored.keyColumnsWithoutValue.nonEmpty)(stored.keyColumnsWithoutValue)
        val dedupe = Option.when(source.config.rowKey.isDefined || source.config.skipRepeatedDeliveries || counts.lastUnchangedAt.isDefined ||
          unseen.isDefined)(
          WebhookDedupeResponse(counts.leftOutRows, counts.replacedRows, counts.rowsWithoutKey, counts.repeatedDeliveries,
            counts.deliveriesWithoutId, counts.repeatsKnownSince.map(_.toString), counts.lastUnchangedAt.map(_.toString), unseen))
        if (source.config.service.isEmpty)
          Future.successful(Right(WebhookTokenStatusResponse(
            active = token.isDefined,
            createdAt = token.map(_.createdAt.toString),
            lastUsedAt = token.flatMap(_.lastUsedAt).map(_.toString),
            lastDelivery = lastDelivery,
            stored = rows,
            dedupe = dedupe
          )))
        else
          dataSourceRepo.webhookSigningStatus(user, id).map { secret =>
            Right(WebhookTokenStatusResponse(
              active = secret.isDefined,
              createdAt = secret.map(_.createdAt.toString),
              lastUsedAt = secret.flatMap(_.lastUsedAt).map(_.toString),
              lastDelivery = lastDelivery,
              stored = rows,
              lastResult = for {
                s      <- secret
                result <- s.lastResult
                at     <- s.lastResultAt
              } yield WebhookLastResultResponse(result, at.toString, s.lastRefusal),
              lastLimitedAt = secret.flatMap(_.lastLimitedAt).map(_.toString),
              dedupe = dedupe
            ))
          }
      }
    }

  def revoke(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (user.tokenId.isDefined) Future.successful(Left(SessionRequired))
    else
      tokenSource(id, user) {
        dataSourceRepo.revokeWebhookToken(user, id).map { _ =>
          audit("data_source.ingest_token.revoke", id, user)
          Right(())
        }
      }
}
