package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.PinnedExchange
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.duration._

/** HEL-595: the pure rules: the config shape (D1), when two base URLs are the same destination (D5), which texts a run and a route keep (D6),
 *  and how early a cached token is given up (D3). */
class ClientCredentialsRulesSpec extends AnyWordSpec with Matchers {

  private val block = JsObject("tokenUrl" -> JsString("https://auth.example.test/token"), "clientId" -> JsString("id"))
  private val config = JsObject("authType" -> JsString("oauth2_client_credentials"), "clientCredentials" -> block)

  private def validate(c: JsObject = config, baseUrl: String = "https://api.example.test", kind: String = "rest_api") =
    ClientCredentialsRules.validate(kind, baseUrl, c)

  "ClientCredentialsRules" should {

    "normalise the block and default clientAuth to basic" in {
      val settings = validate().toOption.get.settings
      settings shouldBe ClientCredentialsSettings("https://auth.example.test/token", "id", None, "basic")
      validate().toOption.get.config.fields("clientCredentials").asJsObject.fields("clientAuth") shouldBe JsString("basic")
    }

    "bound the lengths" in {
      def withBlock(k: String, v: String) = JsObject(config.fields + ("clientCredentials" -> JsObject(block.fields + (k -> JsString(v)))))
      validate(withBlock("clientId", "a" * 512)).isRight shouldBe true
      validate(withBlock("clientId", "a" * 513)).isLeft shouldBe true
      validate(withBlock("scope", "a" * 2049)).isLeft shouldBe true
      validate(withBlock("tokenUrl", "https://auth.example.test/" + "a" * 2048)).isLeft shouldBe true
      validate(withBlock("scope", "a\"b")).isLeft shouldBe true
    }

    "allow http only through its scheme seam" in {
      val plain = JsObject(config.fields + ("clientCredentials" -> JsObject(block.fields + ("tokenUrl" -> JsString("http://t.test/x")))))
      ClientCredentialsRules.validate("rest_api", "http://a.test", plain).isLeft shouldBe true
      ClientCredentialsRules.validate("rest_api", "http://a.test", plain, Set("http", "https")).isRight shouldBe true
    }

    "name an unknown key and never its value" in {
      val disguised = validate(baseUrl = "https://api.vendor.example@other.example.test/v1").left.toOption.get
      disguised shouldBe "baseUrl must have no user-info for this authType"
      // Both addresses are shown to the person who enters the secret, so both need an origin that can be printed.
      validate(baseUrl = "https:///v1").left.toOption.get should include("baseUrl")
      val message = validate(JsObject(config.fields + ("clientSecret" -> JsString("PASTED-42")))).left.toOption.get
      message should include("clientSecret")
      message should not include "PASTED-42"
    }
  }

  "the sign-in messages" should {
    "be kept by a run, and only unavailable is busy" in {
      val kept = Vector(OAuthTokenMessages.Refused, OAuthTokenMessages.ScopeRefused, OAuthTokenMessages.GrantNotAllowed, OAuthTokenMessages.status(404),
        OAuthTokenMessages.Unusable, OAuthTokenMessages.Unavailable, OAuthTokenMessages.EgressRefused, OAuthTokenMessages.Incomplete)
      kept.foreach(m => withClue(m)(SourceReadLimits.isLimitError(m) shouldBe true))
      kept.filter(SourceReadLimits.isBusyError) shouldBe Vector(OAuthTokenMessages.Unavailable)
    }
  }

  "the longest read a token must outlive" should {
    "cover the paged deadline and the unpaged read's timeout plus the greatest retry wait" in {
      ClientCredentialsTokenSource.LongestRead should be >= RestPagination.TotalTimeout
      ClientCredentialsTokenSource.LongestRead should be >= PinnedExchange.RequestTimeout + RestRateLimit.MaxMaxWaitSeconds.seconds
    }
  }

  "ConnectorAuthShape" should {
    "round-trip the block, and read an incomplete stored block as none" in {
      val shape = ConnectorAuthShape("oauth2_client_credentials", clientCredentials = Some(ClientCredentialsSettings("https://t.test/x", "id", Some("a b"), "body")))
      ConnectorAuthShape.parse(ConnectorAuthShape.encode(shape)) shouldBe shape
      ConnectorAuthShape.parse("""{"authType":"oauth2_client_credentials","clientCredentials":{"clientId":"x"}}""").clientCredentials shouldBe None
    }
  }
}
