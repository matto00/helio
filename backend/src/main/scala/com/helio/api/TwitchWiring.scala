package com.helio.api

import com.helio.api.routes.twitch.TwitchOAuthRoutes
import com.helio.domain.connectors.TwitchConnectorDriver
import com.helio.domain.features.FeatureFlags
import com.helio.infrastructure.email.AppOrigin
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, OAuthGrantStateStore}
import com.helio.infrastructure.persistence.twitch.TwitchGrantRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.twitch._
import org.apache.pekko.actor.typed.ActorSystem

/** HEL-2257: constructs the Twitch grant and source pieces once, before every service that reads a `twitch` source. The consent flow is OFF
 *  unless the three `TWITCH_*` settings and `HELIO_APP_URL` are present, and then no background check is made either. */
private[api] final class TwitchWiring(
    dbContext: DbContext,
    appOrigin: Option[AppOrigin],
    settings: TwitchSettings,
    featureGate: FeatureGate
)(implicit system: ActorSystem[_]) {

  private val ec = system.executionContext

  private val credentials =
    new ConnectorCredentialRepository(dbContext, settings.secretBackend.getOrElse(new EncryptedSecretBackend(new EnvMasterKeyProvider())))(ec)

  val grants: TwitchGrantRepository = new TwitchGrantRepository(dbContext, credentials)(ec)

  private val http        = settings.http.getOrElse(new TwitchHttp())
  private val clientId    = settings.clientId.getOrElse("")
  private val redirectUri = settings.redirectUri.map(_.trim).getOrElse("")
  private val client      = new TwitchTokenClient(http, clientId, settings.clientSecret.getOrElse(""), redirectUri)(ec)
  private val tokens      = new TwitchTokenProvider(grants, client)

  private val configured: Boolean = Seq(settings.clientId, settings.clientSecret, settings.redirectUri).forall(_.exists(_.trim.nonEmpty))

  val driver: TwitchConnectorDriver =
    new TwitchConnectorDriver(tokens, http, clientId, id => featureGate.decide(FeatureFlags.TwitchSource, id))

  private val service = new TwitchGrantService(
    if (configured && appOrigin.isDefined) Some(TwitchOAuthConfig(clientId, redirectUri)) else None,
    new OAuthGrantStateStore(dbContext, "twitch_grant_states")(ec),
    grants,
    client
  )(ec)

  val routes = new TwitchOAuthRoutes(service, appOrigin, featureGate)

  val validationPass: TwitchValidationPass = new TwitchValidationPass(
    grants,
    tokens,
    () => if (configured) featureGate.resolver.tiersOn(FeatureFlags.TwitchSource) else Set.empty
  )(ec)
}
