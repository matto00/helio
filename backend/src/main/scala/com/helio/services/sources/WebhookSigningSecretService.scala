package com.helio.services.sources

import com.helio.api.protocols.sources.WebhookSigningSecretResponse
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, WebhookSource}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError
import com.helio.services.audit.AuditService
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import com.helio.services.sources.signing.{SecretPolicy, WebhookSignatureScheme, WebhookSignatureSchemes}
import spray.json.{JsObject, JsString, JsonParser, JsonParserSettings, ParserInput}

import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.{Base64, UUID}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-2271 (design D5): a signed webhook source's secret. Set and removed by the owner's session only, stored only as an encrypted
 *  `connector_credentials` row, answered once when Helio made it. No refusal, audit row or log line holds it: a request body that does not
 *  parse gets fixed text, because a parser's message quotes what it read. */
final class WebhookSigningSecretService(
    dataSourceRepo: DataSourceRepository,
    credentials: ConnectorCredentialRepository,
    featureGate: FeatureGate,
    auditService: AuditService = null
)(implicit ec: ExecutionContext) {

  import WebhookSigningSecretService._

  private val random = new SecureRandom()

  def set(
      id: DataSourceId,
      user: AuthenticatedUser,
      sessionTokenHash: Option[String],
      requestBody: Option[String] // `None`: a body that could not be read
  ): Future[Either[ServiceError, WebhookSigningSecretResponse]] =
    if (user.tokenId.isDefined) Future.successful(Left(SessionRequired))
    else
      featureGate.require(FeatureFlags.WebhookSource, user.id, AuthRefusal.WebhookSourceOff).flatMap {
        case Left(refusal) => Future.successful(Left(refusal))
        case Right(()) =>
          signedSource(id, user) { scheme =>
            valueOf(scheme, requestBody) match {
              case Left(refusal) => Future.successful(Left(refusal))
              case Right((value, shown)) => store(id, user, sessionTokenHash, value, shown)
            }
          }
      }

  def revoke(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    if (user.tokenId.isDefined) Future.successful(Left(SessionRequired))
    else
      signedSource(id, user) { _ =>
        dataSourceRepo.revokeWebhookSigningSecret(user, id).map { _ =>
          audit("data_source.signing_secret.revoke", id, user)
          Right(())
        }
      }

  private def signedSource[A](id: DataSourceId, user: AuthenticatedUser)(
      body: WebhookSignatureScheme => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] =
    dataSourceRepo.findByIdOwned(id, user).flatMap {
      case Some(source: WebhookSource) =>
        source.config.service.flatMap(WebhookSignatureSchemes.byId).fold(Future.successful(Left(TakesToken): Either[ServiceError, A]))(body)
      case _ => Future.successful(Left(notFound))
    }

  /** The secret to store, and the part of it the answer may show. */
  private def valueOf(scheme: WebhookSignatureScheme, requestBody: Option[String]): Either[ServiceError, (String, Option[String])] =
    scheme.secretPolicy match {
      // Its body is not used, but one that could not be read is still no request to make a secret.
      case SecretPolicy.Created if requestBody.isEmpty => Left(Unreadable)
      case SecretPolicy.Created =>
        val bytes = new Array[Byte](32)
        random.nextBytes(bytes)
        val value = CreatedPrefix + Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
        Right(value -> Some(value))
      case SecretPolicy.Pasted(accepts, refusal) =>
        requestBody
          .flatMap(body => Try(JsonParser(ParserInput(body), BodySettings)).toOption)
          .collect { case o: JsObject => o.fields.get("secret") }
          .collect { case Some(JsString(s)) => s.trim }
          .filter(accepts)
          .map(value => value -> None)
          .toRight(ServiceError.BadRequest(refusal))
    }

  private def store(
      id: DataSourceId,
      user: AuthenticatedUser,
      sessionTokenHash: Option[String],
      value: String,
      shown: Option[String]
  ): Future[Either[ServiceError, WebhookSigningSecretResponse]] =
    credentials.insertAction(user.id, s"webhook:${id.value}", value) match {
      case Left(_) => Future.successful(Left(ServiceError.ServiceUnavailable(StorageUnavailable, RetrySeconds)))
      case Right((insert, meta)) =>
        val now = Instant.now().truncatedTo(ChronoUnit.MICROS)
        sessionTokenHash
          .fold(Future.successful(Option(false)))(session =>
            dataSourceRepo.setWebhookSigningSecretIfSessionAlive(user, id, session, insert, UUID.fromString(meta.id.value), now))
          .map {
            case Some(false) => Left(ServiceError.Unauthorized("Unauthorized"))
            case None        => Left(notFound)
            case Some(true) =>
              audit("data_source.signing_secret.create", id, user)
              Right(WebhookSigningSecretResponse(now.toString, shown))
          }
    }

  private def audit(action: String, id: DataSourceId, user: AuthenticatedUser): Unit =
    if (auditService != null)
      auditService.record(Some(user.id), user.tokenId, user.source, action, "data_source", Some(id.value), JsObject.empty)
}

object WebhookSigningSecretService {
  /** Helio's own secrets (GitHub's), so a scanner can tell what it found. */
  private val CreatedPrefix = "helio_whs_"

  private val BodySettings = JsonParserSettings.default.withMaxDepth(8)

  private val SessionRequired    = ServiceError.Forbidden("This needs a signed-in session, not an access token")
  private val notFound           = ServiceError.NotFound("Data source not found")
  private val TakesToken         = ServiceError.BadRequest("This source takes an ingest token, not a signing secret")
  private val Unreadable         = ServiceError.BadRequest("The request body is too large or could not be read")
  private val StorageUnavailable = "The secret could not be stored; secret storage is not available on this server"
  private val RetrySeconds       = 60L
}
