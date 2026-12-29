package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class ConnectorAuthTypeSpec extends AnyWordSpec with Matchers {

  "ConnectorAuthType" should {

    // HEL-504: oauth2 is implemented for the google_sheets provider, so every declared value is now implemented.
    // HEL-527: plus service_account (BigQuery). HEL-568: plus access_key (Amazon S3). HEL-595: plus oauth2_client_credentials.
    // HEL-542: plus key_pair (Snowflake).
    "declare every auth value as implemented" in {
      ConnectorAuthType.all.map(_.wire) shouldBe
        Vector("none", "bearer", "api_key", "basic", "oauth2", "service_account", "access_key", "oauth2_client_credentials", "key_pair",
          "oauth2_authorization_code")
      ConnectorAuthType.all.foreach(_.implemented shouldBe true)
    }
  }

  // GUARD, not a red test: ConnectorAuthShape is untouched by this change, so these pass before and after.
  "ConnectorAuthShape (stored rows)" should {

    "read every pre-change row shape back unchanged" in {
      ConnectorAuthShape.parse("""{"authType":"none"}""") shouldBe ConnectorAuthShape("none")
      ConnectorAuthShape.parse("""{"authType":"bearer","defaultHeaders":{"X":"1"},"implicit":true}""") shouldBe
        ConnectorAuthShape("bearer", defaultHeaders = Map("X" -> "1"), `implicit` = true)
      ConnectorAuthShape.parse("""{"authType":"api_key","apiKeyName":"k","apiKeyPlacement":"query"}""") shouldBe
        ConnectorAuthShape("api_key", Some("k"), Some("query"))
    }
  }
}
