package com.helio.services.googlesheets

import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository

import scala.concurrent.ExecutionContext

/** HEL-504 D6: the ONE Google Sheets token provider of a process, and the adapter the REST driver reads tokens through. `Main` builds this
 *  once before the driver and hands `provider` to `ApiRoutes` (through `GoogleSheetsSettings.tokenProvider`), so a token the driver
 *  refreshes is the token the grant routes see. */
final class GoogleSheetsTokenWiring(val provider: GoogleSheetsTokenProvider, val tokenSource: GoogleSheetsConnectorTokenSource)

object GoogleSheetsTokenWiring {

  def build(credentials: ConnectorCredentialRepository, grants: GoogleSheetsGrantRepository, client: GoogleTokenClient, clock: Clock)(implicit
      ec: ExecutionContext
  ): GoogleSheetsTokenWiring = {
    val provider = new GoogleSheetsTokenProvider(grants, credentials, client, clock)
    new GoogleSheetsTokenWiring(provider, new GoogleSheetsConnectorTokenSource(provider))
  }
}
