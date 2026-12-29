package com.helio.api

import com.helio.api.routes.sources.ConnectorSignInRoutes
import com.helio.domain.connectors.ClientCredentialsRules
import com.helio.infrastructure.email.AppOrigin
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.oauth.{ConnectorSignInService, OAuthTokenClient}
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.slf4j.LoggerFactory

/** HEL-2275 D2: what signing in to a provider needs from the process. Production passes none of it: the public API origin is read from
 *  `HELIO_API_URL` and the app origin is the one of `HELIO_APP_URL`. A spec passes its own origins, a loopback token client and `http`. */
final case class ConnectorSignInSettings(
    apiUrl: Option[String] = sys.env.get(ConnectorSignInSettings.ApiUrlVar),
    appOrigin: Option[AppOrigin] = None,
    tokenClient: Option[OAuthTokenClient] = None,
    schemes: Set[String] = ClientCredentialsRules.HttpsOnly
)

object ConnectorSignInSettings {
  val ApiUrlVar: String = "HELIO_API_URL"

  /** The one redirect address every Connector registers with its provider. */
  val CallbackPath: String = "/api/connectors/oauth/callback"
}

/** HEL-2275: the sign-in service and routes, built once. */
private[api] final class ConnectorSignInWiring(
    settings: ConnectorSignInSettings,
    processAppOrigin: Option[AppOrigin],
    connectorRepo: ConnectorRepository
)(implicit system: ActorSystem[_]) {

  private val ec  = system.executionContext
  private val log = LoggerFactory.getLogger(classOf[ConnectorSignInWiring])

  private val appOrigin: Option[AppOrigin] = settings.appOrigin.orElse(processAppOrigin)

  private val apiOrigin: Either[String, AppOrigin] =
    settings.apiUrl.map(_.trim).filter(_.nonEmpty)
      .toRight(s"${ConnectorSignInSettings.ApiUrlVar} is not set")
      .flatMap(AppOrigin.parse(_, ConnectorSignInSettings.ApiUrlVar))

  /** `None` when this server lacks `HELIO_API_URL` or `HELIO_APP_URL`; nothing is ever derived from a request. */
  val redirectAddress: Option[String] = apiOrigin.toOption.filter(_ => appOrigin.isDefined).map(_.url(ConnectorSignInSettings.CallbackPath))

  if (redirectAddress.isEmpty)
    log.warn(s"Signing in to a provider is unavailable: ${apiOrigin.left.getOrElse("HELIO_APP_URL is not set")}")

  val schemes: Set[String] = settings.schemes

  val service: ConnectorSignInService = new ConnectorSignInService(
    connectorRepo,
    connectorRepo.oauthGrants,
    settings.tokenClient.getOrElse(
      new OAuthTokenClient(ContentSourceSupport.defaultResolveHost, (_, address) => ContentSourceSupport.isBlockedAddress(address))),
    redirectAddress,
    settings.schemes
  )(ec)

  val routes: ConnectorSignInRoutes = new ConnectorSignInRoutes(service, appOrigin)
}
