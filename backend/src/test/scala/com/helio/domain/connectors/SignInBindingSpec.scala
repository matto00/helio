package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2275 D3 and D8: which changes end a sign-in. Each part of the binding is changed alone. */
class SignInBindingSpec extends AnyWordSpec with Matchers {

  private val settings = AuthorizationCodeSettings(
    "https://auth.example.test/authorize", "https://login.example.test/token", "client", Some("read"), "basic")
  private val baseUrl = "https://api.example.test/v1"

  private def binding(s: AuthorizationCodeSettings = settings, base: String = baseUrl): String = SignInBinding.of(s, base)

  "the sign-in binding" should {

    Seq(
      "authorization URL" -> binding(settings.copy(authorizationUrl = "https://other.example.test/authorize")),
      "token URL"         -> binding(settings.copy(tokenUrl = "https://other.example.test/token")),
      "client ID"         -> binding(settings.copy(clientId = "another client")),
      "scope"             -> binding(settings.copy(scope = Some("write"))),
      "base URL's origin" -> binding(base = "https://other.example.test/v1")
    ).foreach { case (part, changed) =>
      s"change with the $part" in {
        changed should not be binding()
      }
    }

    "stay for another path on the same origin, and for another way of sending the client secret" in {
      binding(base = "https://api.example.test/v2") shouldBe binding()
      binding(settings.copy(clientAuth = "body")) shouldBe binding()
    }
  }
}
