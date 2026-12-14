package com.helio.api.http

/** HEL-2093: whether the e2e-only test hooks (today: `POST /api/test-hooks/rate-limit/reset`) are mounted at all.
 *
 *  A pure function of the environment, decided once at the single production construction site (`ApiRoutes`'s default
 *  argument, which passes `sys.env`). Enabled only when BOTH hold:
 *   - `HELIO_E2E_TEST_HOOKS` is exactly the string `true` (`TRUE`, `1`, ` true` and the empty string all disable), and
 *   - `K_SERVICE` is absent. Cloud Run always sets `K_SERVICE` and a deploy cannot unset it, so a flag that leaks into a
 *     production deploy still leaves the hooks off.
 *
 *  Disabled means the routes are not mounted: an unknown-route `404`, no code path to reach. The flag is set only by
 *  `scripts/e2e-backend.sh start`; `scripts/check-no-e2e-test-hooks-in-deploy.mjs` fails CI if any deploy configuration
 *  names it. */
final case class TestHooksConfig(enabled: Boolean)

object TestHooksConfig {

  val FlagVariable: String = "HELIO_E2E_TEST_HOOKS"

  /** The Cloud Run service marker (`K_SERVICE`). */
  val CloudRunMarker: String = "K_SERVICE"

  def fromEnv(env: Map[String, String]): TestHooksConfig =
    TestHooksConfig(enabled = env.get(FlagVariable).contains("true") && !env.contains(CloudRunMarker))
}
