package com.helio.infrastructure.persistence.googlesheets

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.OAuthGrantStateStore

import scala.concurrent.ExecutionContext

/** HEL-492 D3: the Sheets grant's OAuth state (`google_sheets_grant_states`, V165), on the shared [[OAuthGrantStateStore]]. */
class GoogleSheetsGrantStateRepository(ctx: DbContext)(implicit ec: ExecutionContext)
    extends OAuthGrantStateStore(ctx, "google_sheets_grant_states")
