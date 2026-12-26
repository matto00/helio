package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class SecretDestinationSpec extends AnyWordSpec with Matchers {

  "SecretDestination.sameOrigin" should {
    "compare scheme, host and effective port" in {
      SecretDestination.sameOrigin("https://api.test/v1", "https://API.test:443/v2?x=1") shouldBe true
      SecretDestination.sameOrigin("https://api.test", "http://api.test") shouldBe false
      SecretDestination.sameOrigin("https://api.test", "https://api.test:8443") shouldBe false
      SecretDestination.sameOrigin("https://api.test", "https://api.test.other.test") shouldBe false
      SecretDestination.sameOrigin("https://api.test", "https://api.test@other.test") shouldBe false
    }
    "never treat an address it cannot parse as the same origin" in {
      SecretDestination.sameOrigin("not a url", "not a url") shouldBe false
      SecretDestination.sameOrigin("/relative", "/relative") shouldBe false
    }
  }

  "SecretDestination.printableOrigin" should {
    "be empty for an address it cannot parse" in {
      SecretDestination.printableOrigin("not a url") shouldBe None
      SecretDestination.printableOrigin("/relative") shouldBe None
    }
  }

  "SecretDestination.describe" should {
    "print only scheme, host and a non-default port" in {
      SecretDestination.describe("https://API.test:443/v1?key=x") shouldBe "https://api.test"
      SecretDestination.describe("http://api.test:8080/v1") shouldBe "http://api.test:8080"
      SecretDestination.describe("https://someone:made-up@api.test/v1") shouldBe "https://api.test"
      SecretDestination.describe("https://[2001:db8::1]:8443/v1") shouldBe "https://[2001:db8::1]:8443"
    }
    "not echo an address it cannot parse" in {
      SecretDestination.describe("not a url") shouldBe "its current address"
    }
  }
}
