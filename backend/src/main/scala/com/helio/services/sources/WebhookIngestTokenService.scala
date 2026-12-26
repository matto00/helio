package com.helio.services.sources

import com.helio.api.protocols.sources.{WebhookLastDeliveryResponse, WebhookStoredRowsResponse, WebhookTokenCreatedResponse, WebhookTokenStatusResponse}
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

  private def audit(action: String, id: DataSourceId, user: AuthenticatedUser): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "data_source", Some(id.value), JsObject.empty)

  private def owned[A](id: DataSourceId, user: AuthenticatedUser)(body: => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case Some(_: WebhookSource) => body
      case _                      => Future.successful(Left(notFound))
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
          owned(id, user) {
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

  def status(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, WebhookTokenStatusResponse]] =
    owned(id, user) {
      dataSourceRepo.webhookTokenStatus(user, id).map { case (token, delivery, stored) =>
        Right(WebhookTokenStatusResponse(
          active = token.isDefined,
          createdAt = token.map(_.createdAt.toString),
          lastUsedAt = token.flatMap(_.lastUsedAt).map(_.toString),
          lastDelivery = delivery.map(d => WebhookLastDeliveryResponse(d.receivedAt.toString, d.rowCount)),
          stored = WebhookStoredRowsResponse(stored.rowCount, stored.byteCount, stored.droppedRows, stored.lastDroppedAt.map(_.toString))
        ))
      }
    }

  def revoke(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (user.tokenId.isDefined) Future.successful(Left(SessionRequired))
    else
      owned(id, user) {
        dataSourceRepo.revokeWebhookToken(user, id).map { _ =>
          audit("data_source.ingest_token.revoke", id, user)
          Right(())
        }
      }
}
