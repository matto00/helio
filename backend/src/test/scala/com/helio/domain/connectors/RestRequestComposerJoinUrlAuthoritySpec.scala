package com.helio.domain.connectors

import org.apache.pekko.http.scaladsl.model.Uri
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1862 design D3: whatever an endpoint holds, the joined URL keeps the connector's own base authority, so the
 *  assistant gate may key a `connectorId` call on the connector's saved base URL alone. Pins [[RestRequestComposer.joinUrl]]. */
class RestRequestComposerJoinUrlAuthoritySpec extends AnyWordSpec with Matchers {

  "RestRequestComposer.joinUrl" should {
    "keep the base authority for endpoints that look like hosts, userinfo or schemes" in {
      val bases = Seq("https://api.example.com/v1", "https://api.example.com/v1/", "https://api.example.com")
      for {
        base     <- bases
        endpoint <- Seq("@attacker.net", ".attacker.net", "//attacker.net/x", "http://attacker.net/", "/@attacker.net", ":8080")
      } {
        val joined    = RestRequestComposer.joinUrl(base, endpoint)
        val authority = Uri(joined).authority
        withClue(s"base=$base endpoint=$endpoint joined=$joined") {
          authority.host.address shouldBe "api.example.com"
          authority.userinfo shouldBe ""
          authority.port shouldBe 0
        }
      }
    }
  }
}
