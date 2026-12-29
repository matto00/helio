package com.helio.services.oauth

import com.helio.domain.connectors.{AuthorizationCodeRules, AuthorizationCodeSettings, ConnectorAuthShape, OAuthTokenMessages, SignInBinding}
import com.helio.domain.model.{AuthenticatedUser, Connector, ConnectorId}
import com.helio.infrastructure.persistence.sources.{ConnectorOAuthRepository, ConnectorRepository, SpentState}
import com.helio.services.ServiceError
import com.helio.services.auth.AuthRefusal
import org.apache.pekko.http.scaladsl.model.Uri
import org.slf4j.LoggerFactory

import java.net.URI
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-2275 D2, D4: signing a Connector's owner in at its provider, apart from HTTP. `redirectAddress` is `None` on a server without
 *  `HELIO_API_URL` or `HELIO_APP_URL`: nothing is started or finished there. Only the Connector's owner reaches anything here. */
final class ConnectorSignInService(
    connectors: ConnectorRepository,
    grants: ConnectorOAuthRepository,
    client: OAuthTokenClient,
    val redirectAddress: Option[String],
    allowedSchemes: Set[String]
)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[ConnectorSignInService])

  private val Unavailable: ServiceError = ServiceError.AuthRefused(AuthRefusal.SignInUnavailable)
  private val NotFound: ServiceError    = ServiceError.NotFound("Connector not found")

  /** The caller's own Connector of this type, completed. */
  private def signable(id: ConnectorId, user: AuthenticatedUser): Future[Either[ServiceError, (Connector, AuthorizationCodeSettings)]] =
    connectors.findByIdOwned(id, user).map {
      case None => Left(NotFound)
      case Some(c) =>
        val shape = ConnectorAuthShape.parse(c.config)
        shape.authorizationCode.filter(_ => shape.authType == AuthorizationCodeRules.AuthType) match {
          case None                      => Left(ServiceError.BadRequest("This connector has no sign-in"))
          case Some(_) if c.isPending    => Left(ServiceError.BadRequest("This connector is waiting for its client secret: finish it first"))
          case Some(settings)            => Right(c -> settings)
        }
    }

  /** The URL the browser goes to: the stored authorization URL with its query kept, plus a single-use state and PKCE. */
  def start(id: ConnectorId, user: AuthenticatedUser): Future[Either[ServiceError, String]] =
    signable(id, user).flatMap {
      case Left(error) => Future.successful(Left(error))
      case Right((connector, settings)) =>
        redirectAddress match {
          case None => Future.successful(Left(Unavailable))
          case Some(_) if !navigable(settings.authorizationUrl) =>
            Future.successful(Left(ServiceError.BadRequest("config.authorizationCode.authorizationUrl must be an absolute https URL")))
          case Some(redirect) =>
            grants.issueState(user.id, connector.id, SignInBinding.of(settings, connector.baseUrl)).map { issued =>
              val params = Vector("response_type" -> "code", "client_id" -> settings.clientId, "redirect_uri" -> redirect) ++
                settings.scope.map("scope" -> _) ++
                Vector("state" -> issued.state, "code_challenge" -> issued.codeChallenge, "code_challenge_method" -> "S256")
              val added = Uri.Query(params: _*).toString
              val url   = settings.authorizationUrl
              // Appended as text, so the stored query reaches the provider byte for byte.
              val joint = if (!url.contains('?')) "?" else if (url.endsWith("?") || url.endsWith("&")) "" else "&"
              Right(url + joint + added)
            }
        }
    }

  private def navigable(url: String): Boolean =
    Try(new URI(url)).toOption.flatMap(u => Option(u.getScheme)).exists(s => allowedSchemes(s.toLowerCase))

  /** The status the callback redirects with. The state is spent first and only for that user; the token URL is called only for a state
   *  that was good, on a Connector still set up as it was, when the provider answered with a code. */
  def complete(user: AuthenticatedUser, code: Option[String], state: Option[String], error: Option[String]): Future[String] = {
    val outcome: Future[String] = (redirectAddress, state) match {
      case (None, _)                 => Future.successful("unavailable")
      case (_, None)                 => Future.successful("invalid_state")
      case (Some(redirect), Some(s)) =>
        grants.consumeState(user.id, s).flatMap {
          case None        => Future.successful("invalid_state")
          case Some(spent) => finish(user, spent, code, error, redirect)
        }
    }
    outcome.recover { case NonFatal(e) =>
      log.warn("Connector sign-in callback failed ({})", e.getClass.getName)
      "unavailable"
    }
  }

  private def finish(user: AuthenticatedUser, spent: SpentState, code: Option[String], error: Option[String], redirect: String): Future[String] =
    signable(spent.connectorId, user).flatMap {
      case Right((connector, settings)) if SignInBinding.of(settings, connector.baseUrl) == spent.boundTo =>
        (error, code) match {
          case (Some("access_denied"), _) => Future.successful("access_denied")
          case (None, Some(c))            => exchange(user, connector, settings, c, spent, redirect)
          case _                          => Future.successful("exchange_failed")
        }
      case _ => Future.successful("invalid_state")
    }

  private def exchange(user: AuthenticatedUser, connector: Connector, settings: AuthorizationCodeSettings, code: String, spent: SpentState,
      redirect: String): Future[String] =
    secretOf(connector).flatMap { secret =>
      val asked = System.nanoTime()
      client.exchange(connector.id.value, settings, secret, code, spent.codeVerifier, redirect).flatMap {
        case Left(SignInTokenFailure.Failed(OAuthTokenMessages.Refused))     => Future.successful("client_refused")
        case Left(SignInTokenFailure.Failed(OAuthTokenMessages.Unavailable)) => Future.successful("unavailable")
        case Left(_)                                                        => Future.successful("exchange_failed")
        case Right(tokens) =>
          val times = AuthorizationCodeTokens.timesOf(tokens.lifetime, (System.nanoTime() - asked).nanos)
          grants.prepare(user.id, tokens.accessToken, tokens.refreshToken)
            .fold(Future.failed, grants.storeSignIn(user.id, connector.id, _, times, spent.boundTo, bindingOf))
            .map(stored => if (stored) "signed_in" else "invalid_state")
            .recover { case NonFatal(e) =>
              log.warn("Sign-in tokens could not be stored ({})", e.getClass.getName)
              "storage_unavailable"
            }
      }
    }

  private def bindingOf(baseUrl: String, config: String): Option[String] = {
    val shape = ConnectorAuthShape.parse(config)
    shape.authorizationCode.filter(_ => shape.authType == AuthorizationCodeRules.AuthType).map(SignInBinding.of(_, baseUrl))
  }

  private def secretOf(connector: Connector): Future[String] =
    connector.credentialId
      .fold(Future.successful(Option.empty[String]))(id => grants.readToken(connector.ownerId, UUID.fromString(id.value)))
      .flatMap(_.fold(Future.failed[String](new IllegalStateException("Connector credential not found")))(Future.successful))

  def disconnect(id: ConnectorId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    signable(id, user).flatMap {
      case Left(error)           => Future.successful(Left(error))
      case Right((connector, _)) => grants.disconnect(user.id, connector.id).map(Right(_))
    }

  /** The status of each of the caller's `connectors` that signs in, by id; one query for the list. */
  def statuses(user: AuthenticatedUser, connectors: Seq[Connector]): Future[Map[String, ConnectorSignInStatus]] = {
    val signing = connectors.filter(c => ConnectorAuthShape.parse(c.config).authType == AuthorizationCodeRules.AuthType)
    if (signing.isEmpty) Future.successful(Map.empty)
    else grants.findAll(user.id).map(held =>
      signing.flatMap(c => ConnectorSignInStatus.of(c, held.get(c.id.value)).map(c.id.value -> _)).toMap)
  }
}
