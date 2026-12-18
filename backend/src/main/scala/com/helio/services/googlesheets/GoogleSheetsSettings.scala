package com.helio.services.googlesheets

import com.helio.domain.util.{Clock, SystemClock}
import com.helio.services.auth.EncryptedSecretBackend

/** HEL-492: what `ApiRoutes` needs to build the Sheets grant. Production sets only `redirectUri`
 *  (`GOOGLE_SHEETS_REDIRECT_URI`, optional: the flow is off while it is unset); a spec passes its own token client (Google is
 *  never called), key backend and clock. */
final case class GoogleSheetsSettings(
    redirectUri: Option[String] = None,
    tokenClient: Option[GoogleTokenClient] = None,
    secretBackend: Option[EncryptedSecretBackend] = None,
    clock: Clock = SystemClock,
    // Test seam: points the REAL token client (built when `tokenClient` is None) at a local server instead of Google.
    tokenEndpoint: Option[String] = None
)
