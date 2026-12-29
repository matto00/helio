package com.helio.services.googlesheets

import com.helio.domain.connectors.{ConnectorTokenSource, GoogleSheetsApi, GoogleSheetsMessages}
import com.helio.domain.features.{FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model.{UserId, UserTier}
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.services.features.FeatureGate

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2216 D3/D5: the token source every Sheets read goes through, gated on the CONNECTOR OWNER's tier. `RestConnectorResolver.oauthToken`
 *  asks it for the owner's token for each read (source create's first read, preview, manual refresh, a scheduled or pipeline run, a
 *  grantee's refresh), so this one gate covers every read path, including those with no signed-in viewer. With the flag off for the owner
 *  the read fails with a curated message BEFORE the token provider or Google is touched; the source and its stored rows are kept. */
final class GatedGoogleSheetsTokenSource private[googlesheets] (inner: GoogleSheetsConnectorTokenSource, gate: FeatureGate)
    extends ConnectorTokenSource {

  /** The one provider of the process; the grant routes read tokens through the same instance. */
  def provider: GoogleSheetsTokenProvider = inner.provider

  override def accessTokenFor(owner: UserId, providerName: String): Future[Either[String, String]] =
    if (providerName != GoogleSheetsApi.Provider) inner.accessTokenFor(owner, providerName)
    else
      gate.decide(FeatureFlags.GoogleSheets, owner).flatMap {
        case Some(true)  => inner.accessTokenFor(owner, providerName)
        case Some(false) => Future.successful(Left(GoogleSheetsMessages.Off))
        // The tier could not be read: fail closed with the existing curated "unavailable" text, never the lookup's own error.
        case None => Future.successful(Left(GoogleSheetsConnectorTokenSource.message(GoogleSheetsTokenError.Unavailable)))
      }(ExecutionContext.parasitic)

  /** HEL-2293: the check of a refused token refreshes it, so it sits behind the same gate as a read. */
  override def refused(owner: UserId, providerName: String, token: String): Future[Unit] =
    gate.decide(FeatureFlags.GoogleSheets, owner).flatMap {
      case Some(true) => inner.refused(owner, providerName, token)
      case _          => Future.unit
    }(ExecutionContext.parasitic)
}

/** HEL-504 D6: the ONE Google Sheets token provider of a process, and the adapter the REST driver reads tokens through. `Main` builds this
 *  once before the driver and hands `provider` to `ApiRoutes` (through `GoogleSheetsSettings.tokenProvider`), so a token the driver
 *  refreshes is the token the grant routes see.
 *
 *  HEL-2216 D3: `tokenSource` is ONLY ever the gated one. `build` takes the resolver and an owner-tier lookup as required parameters and
 *  the constructors are not public, so no production code can obtain an ungated source from here. */
final class GoogleSheetsTokenWiring private (val provider: GoogleSheetsTokenProvider, val tokenSource: GatedGoogleSheetsTokenSource)

object GoogleSheetsTokenWiring {

  def build(
      credentials: ConnectorCredentialRepository,
      grants: GoogleSheetsGrantRepository,
      client: GoogleTokenClient,
      clock: Clock,
      featureFlags: FeatureFlagResolver,
      ownerTier: UserId => Future[Option[UserTier]]
  )(implicit ec: ExecutionContext): GoogleSheetsTokenWiring = {
    val provider = new GoogleSheetsTokenProvider(grants, credentials, client, clock)
    val gated    = new GatedGoogleSheetsTokenSource(new GoogleSheetsConnectorTokenSource(provider), new FeatureGate(featureFlags, ownerTier))
    new GoogleSheetsTokenWiring(provider, gated)
  }
}
