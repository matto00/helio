package com.helio.services.auth

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-499 D1/D5/D7: the pure helpers of [[LoginThrottle]]. */
class LoginThrottleSpec extends AnyWordSpec with Matchers {

  "emailKey" should {
    "be a 64-char hex digest that never contains the email" in {
      val k = LoginThrottle.emailKey("Someone@Example.com")
      k should fullyMatch regex "[0-9a-f]{64}"
      k should not include "someone"
    }
    "be the same for any spelling of one normalized email" in {
      LoginThrottle.emailKey("  Someone@Example.COM ") shouldBe LoginThrottle.emailKey("someone@example.com")
    }
    "differ between emails" in {
      LoginThrottle.emailKey("a@example.com") should not be LoginThrottle.emailKey("b@example.com")
    }
  }

  "maskEmail" should {
    "keep the first character of the local part and the domain" in {
      LoginThrottle.maskEmail("someone@example.com") shouldBe "s***@example.com"
    }
    "never return the full email" in {
      LoginThrottle.maskEmail("x@y.io") should not include "x@y"
    }
    "mask a value without an @ entirely" in {
      LoginThrottle.maskEmail("nonsense") shouldBe "***"
    }
  }

  "lockoutMessage" should {
    "say 1 minute for anything up to 60 s, rounding up" in {
      LoginThrottle.lockoutMessage(1) shouldBe "Too many sign-in attempts. Try again in 1 minute."
      LoginThrottle.lockoutMessage(60) shouldBe "Too many sign-in attempts. Try again in 1 minute."
    }
    "round the minutes up" in {
      LoginThrottle.lockoutMessage(61) shouldBe "Too many sign-in attempts. Try again in 2 minutes."
      LoginThrottle.lockoutMessage(900) shouldBe "Too many sign-in attempts. Try again in 15 minutes."
    }
  }
}
