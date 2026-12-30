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
    // HEL-595: the further cases the client-credentials rules rest on.
    "ignore the path, query and fragment" in {
      SecretDestination.sameOrigin("https://api.test", "https://api.test/?a=1#x") shouldBe true
      SecretDestination.sameOrigin("https://api.test/v1?a=1", "https://api.test/v1?a=2") shouldBe true
      SecretDestination.sameOrigin("https://api.test", "HTTPS://API.Test/v1") shouldBe true
    }
    "tell schemes and ports apart, a default port being the same as an explicit one" in {
      SecretDestination.sameOrigin("https://api.test:8443", "http://api.test:8443") shouldBe false
      SecretDestination.sameOrigin("http://api.test:80/x", "http://api.test") shouldBe true
      SecretDestination.sameOrigin("https://api.test:8443", "https://api.test:9443") shouldBe false
      SecretDestination.sameOrigin("https://api.test", "https://api.test:80") shouldBe false
    }
    "tell another host apart, and judge by the host rather than the user-info before it" in {
      SecretDestination.sameOrigin("https://api.test", "https://other.test") shouldBe false
      SecretDestination.sameOrigin("https://api.test", "https://sub.api.test") shouldBe false
      SecretDestination.sameOrigin("https://api.test", "https://other.test@api.test") shouldBe true
    }
    "never treat an unparseable or relative address as an origin, itself included" in {
      Seq("", "https://", "https://api.test:notaport", "https://[::1", "//api.test/v1", "api.test/v1").foreach { bad =>
        withClue(bad)(SecretDestination.sameOrigin(bad, bad) shouldBe false)
        withClue(bad)(SecretDestination.sameOrigin("https://api.test", bad) shouldBe false)
      }
    }
  }

  // Guard for `connectorOrigin.ts`, whose browser `URL` rewrites these; `connectorOrigin.test.ts` has the same rows.
  "a numeric host" should {
    "stay as written, never equal to the dotted form a browser turns it into" in {
      Seq(
        ("https://010.0.0.1/v1", "https://8.0.0.1", "https://010.0.0.1"),
        ("https://0x7F.0.0.1", "https://127.0.0.1", "https://0x7f.0.0.1"),
        ("https://2130706433", "https://127.0.0.1", "https://2130706433"),
        ("https://127.1", "https://127.0.0.1", "https://127.1"),
        ("https://user:pw@010.0.0.1:8443/v1", "https://8.0.0.1:8443", "https://010.0.0.1:8443")
      ).foreach { case (written, rewritten, named) =>
        withClue(written) {
          SecretDestination.sameOrigin(written, rewritten) shouldBe false
          SecretDestination.sameOrigin(written, written) shouldBe true
          SecretDestination.describe(written) shouldBe named
        }
      }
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
