package com.helio.app

import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags, Readiness}

/** HEL-2216 D2: builds the ONE [[FeatureFlagResolver]] of the process from the environment. `Main` passes the same instance to `ApiRoutes`
 *  (and through it to every user response, the brand list and the Sheets routes) and to `GoogleSheetsTokenWiring.build`.
 *
 *  Kept out of `Main.scala` so that file stays under its size budget. Reads nothing but the `env` it is given (a spec passes a map). */
object FeatureFlagWiring {

  /** The settings Google Sheets needs to work at all. `HELIO_APP_URL` is deliberately NOT here (D2a): HEL-1715 blanks it on every e2e backend,
   *  and a missing one only makes Connect answer the curated `503 GOOGLE_SHEETS_UNAVAILABLE` ("not available yet"). */
  private val SheetsSetting = Vector("GOOGLE_SHEETS_REDIRECT_URI", "GOOGLE_CLIENT_ID", "GOOGLE_CLIENT_SECRET")

  def build(env: Map[String, String], log: FeatureFlagLog = FeatureFlagLog.Slf4j): FeatureFlagResolver = {
    def present(name: String): Boolean = env.get(name).exists(_.trim.nonEmpty)

    val missing   = SheetsSetting.filterNot(present)
    val readiness = Map(FeatureFlags.GoogleSheets.name -> (if (missing.isEmpty) Readiness.Ready else Readiness.Missing(missing)))
    val resolver  = FeatureFlagResolver.build(FeatureFlags.all, env.get("HELIO_FEATURE_FLAGS"), readiness, log)

    if (resolver.onForAnyTier(FeatureFlags.GoogleSheets) && !present("HELIO_APP_URL"))
      log.warn(
        s"Feature flag '${FeatureFlags.GoogleSheets.name}' is on but HELIO_APP_URL is not set: the Add source tile shows and Connect answers " +
          "'Google Sheets is not available yet' until it is set"
      )
    resolver
  }
}
