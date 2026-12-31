package com.helio.api

import com.helio.api.routes.googlesheets.GoogleSheetsOAuthRoutes
import com.helio.infrastructure.email.AppOrigin
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.{GoogleSheetsGrantRepository, GoogleSheetsGrantStateRepository}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.googlesheets.{GoogleSheetsGrantService, GoogleSheetsOAuthConfig, GoogleSheetsSettings, GoogleSheetsTokenProvider, GoogleTokenClient}
import org.apache.pekko.actor.typed.ActorSystem

/** HEL-492: constructs the Google Sheets grant (repositories, token client, service, routes) once, off `ApiRoutes`' own
 *  wiring files. The flow is OFF unless `GOOGLE_SHEETS_REDIRECT_URI`, `HELIO_APP_URL` and the Google client id and secret are
 *  all present: start and the callback then answer `503 GOOGLE_SHEETS_UNAVAILABLE`, and the backend boots as before. */
private[api] final class GoogleSheetsWiring(
    dbContext: DbContext,
    googleClientId: String,
    googleClientSecret: String,
    appOrigin: Option[AppOrigin],
    settings: GoogleSheetsSettings,
    // HEL-2216: the flag check the start, status and callback routes run first.
    featureGate: FeatureGate
)(implicit system: ActorSystem[_]) {

  private val ec = system.executionContext

  private val credentials =
    new ConnectorCredentialRepository(dbContext, settings.secretBackend.getOrElse(new EncryptedSecretBackend(new EnvMasterKeyProvider())))(ec)
  private val grants = new GoogleSheetsGrantRepository(dbContext, credentials)(ec)
  private val states = new GoogleSheetsGrantStateRepository(dbContext)(ec)

  /** The ONE redirect URI both legs use: the consent URL's `redirect_uri` and the code exchange's. Trimmed once here, because
   *  Google refuses the exchange (`redirect_uri_mismatch`) unless the two are identical. */
  private val redirectUri: Option[String] = settings.redirectUri.map(_.trim).filter(_.nonEmpty)

  private val config: Option[GoogleSheetsOAuthConfig] =
    for {
      redirect <- redirectUri
      id       <- Some(googleClientId).filter(_.nonEmpty)
      secret   <- Some(googleClientSecret).filter(_.nonEmpty)
      _        <- appOrigin
    } yield GoogleSheetsOAuthConfig(id, secret, redirect)

  /** Real Google token client unless a spec supplied one. Built even when unconfigured (it only holds three strings). */
  val tokenClient: GoogleTokenClient =
    settings.tokenClient.getOrElse {
      val endpoint = settings.tokenEndpoint
      new GoogleTokenClient(googleClientId, googleClientSecret, redirectUri.getOrElse("")) {
        override protected def tokenEndpoint: String = endpoint.getOrElse(super.tokenEndpoint)
      }
    }

  /** The seam the Sheets connector (HEL-504) reads access tokens through. `Main` passes the ONE provider it also gives the driver
   *  (`GoogleSheetsSettings.tokenProvider`, HEL-504 D6) so a refresh by either is seen by both; a spec passes none and gets its own. */
  val tokenProvider: GoogleSheetsTokenProvider =
    settings.tokenProvider.getOrElse(new GoogleSheetsTokenProvider(grants, credentials, tokenClient, settings.clock)(ec))

  private val service = new GoogleSheetsGrantService(config, states, grants, credentials, tokenClient, settings.clock)(ec)

  val routes = new GoogleSheetsOAuthRoutes(service, appOrigin, featureGate)
}
