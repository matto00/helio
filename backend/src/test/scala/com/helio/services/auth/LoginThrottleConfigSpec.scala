package com.helio.services.auth

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-499 D6: each env value parses, and a missing, non-numeric or `< 1` value falls back to the default. */
class LoginThrottleConfigSpec extends AnyWordSpec with Matchers {
  import LoginThrottleConfig._

  "the defaults" should {
    "be 5 failures, a 900 s window and a 900 s cooldown" in {
      Defaults shouldBe LoginThrottleConfig(5, 900L, 900L)
    }
  }

  "parseMaxFailures" should {
    "read a valid value" in { parseMaxFailures(Some("7")) shouldBe 7 }
    "use the default when missing" in { parseMaxFailures(None) shouldBe 5 }
    "fall back on abc" in { parseMaxFailures(Some("abc")) shouldBe 5 }
    "fall back on 0 and on a negative" in {
      parseMaxFailures(Some("0")) shouldBe 5
      parseMaxFailures(Some("-3")) shouldBe 5
    }
  }

  "parseWindowSeconds" should {
    "read a valid value" in { parseWindowSeconds(Some("60")) shouldBe 60L }
    "use the default when missing" in { parseWindowSeconds(None) shouldBe 900L }
    "fall back on abc and on 0" in {
      parseWindowSeconds(Some("abc")) shouldBe 900L
      parseWindowSeconds(Some("0")) shouldBe 900L
    }
  }

  "parseLockoutSeconds" should {
    "read a valid value" in { parseLockoutSeconds(Some(" 120 ")) shouldBe 120L }
    "use the default when missing" in { parseLockoutSeconds(None) shouldBe 900L }
    "fall back on abc and on 0" in {
      parseLockoutSeconds(Some("abc")) shouldBe 900L
      parseLockoutSeconds(Some("0")) shouldBe 900L
    }
  }
}
