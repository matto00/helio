package com.helio.api.http

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2093: the e2e test-hook gate is a pure function of the environment, so every production-safety case is decided
 *  here without any server: only the exact flag value `true`, and never on Cloud Run (`K_SERVICE` present). */
class TestHooksConfigSpec extends AnyWordSpec with Matchers {

  "TestHooksConfig.fromEnv" should {

    "be disabled for an empty environment (the production default)" in {
      TestHooksConfig.fromEnv(Map.empty).enabled shouldBe false
    }

    "be enabled for exactly HELIO_E2E_TEST_HOOKS=true off Cloud Run" in {
      TestHooksConfig.fromEnv(Map("HELIO_E2E_TEST_HOOKS" -> "true")).enabled shouldBe true
    }

    "be disabled when the flag leaks onto Cloud Run (K_SERVICE present, even empty)" in {
      TestHooksConfig.fromEnv(Map("HELIO_E2E_TEST_HOOKS" -> "true", "K_SERVICE" -> "helio-backend")).enabled shouldBe false
      TestHooksConfig.fromEnv(Map("HELIO_E2E_TEST_HOOKS" -> "true", "K_SERVICE" -> "")).enabled shouldBe false
    }

    "be disabled for any other flag value" in {
      for (v <- Seq("TRUE", "True", "1", "yes", "on", " true", "true ", "")) {
        withClue(s"value '$v': ") { TestHooksConfig.fromEnv(Map("HELIO_E2E_TEST_HOOKS" -> v)).enabled shouldBe false }
      }
    }
  }
}
