package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** Regression coverage for a root-caused bug found during HEL-822 cycle-2 verification: a bare
 *  `jsonFormat5`-derived format treats every field as required on read, ignoring Scala default
 *  values for `defaultHeaders`/`implicit` — every pre-HEL-822 `connectors.config` row (written
 *  before `implicit` existed) would silently parse-fail and fall back to `authType = "none"`
 *  with an EMPTY `defaultHeaders`, discarding a real Connector's stored auth shape without any
 *  signal. `ConnectorAuthShape.format` is hand-rolled specifically to avoid this. */
class ConnectorAuthShapeSpec extends AnyWordSpec with Matchers {

  "ConnectorAuthShape.parse" should {

    "defaults `implicit` to false and preserves authType/defaultHeaders for a pre-HEL-822 blob missing the `implicit` key" in {
      val preHel822Blob = """{"authType":"bearer","defaultHeaders":{"X-Env":"prod"}}"""
      val parsed = ConnectorAuthShape.parse(preHel822Blob)
      parsed.authType shouldBe "bearer"
      parsed.defaultHeaders shouldBe Map("X-Env" -> "prod")
      parsed.`implicit` shouldBe false
    }

    "defaults `defaultHeaders` to empty and `implicit` to false when both are absent" in {
      val parsed = ConnectorAuthShape.parse("""{"authType":"none"}""")
      parsed.authType shouldBe "none"
      parsed.defaultHeaders shouldBe Map.empty
      parsed.`implicit` shouldBe false
    }

    "round-trips authType/apiKeyName/apiKeyPlacement/defaultHeaders/implicit through encode -> parse" in {
      val shape = ConnectorAuthShape(
        authType        = "api_key",
        apiKeyName      = Some("X-Api-Key"),
        apiKeyPlacement = Some("header"),
        defaultHeaders  = Map("Accept" -> "application/xml"),
        `implicit`      = true
      )
      ConnectorAuthShape.parse(ConnectorAuthShape.encode(shape)) shouldBe shape
    }

    "falls back to authType = \"none\" for genuinely non-JSON input, never throwing" in {
      ConnectorAuthShape.parse("not json at all").authType shouldBe "none"
    }

    "falls back to authType = \"none\" for a JSON array (not an object)" in {
      ConnectorAuthShape.parse("[1,2,3]").authType shouldBe "none"
    }
  }

  // HEL-514 D1: `brand` is the stored brand id. Rows written before it existed must still read, and must not gain a `brand` key.
  "ConnectorAuthShape.parse brand read-back (HEL-514 D1)" should {

    val verbatimBeforeBrand = Vector(
      ("HEL-822 none", """{"authType":"none","defaultHeaders":{},"implicit":false}""", "none"),
      ("HEL-822 implicit", """{"authType":"bearer","defaultHeaders":{"X-Env":"prod"},"implicit":true}""", "bearer"),
      ("HEL-821 pre-implicit", """{"authType":"api_key","apiKeyName":"X-K","apiKeyPlacement":"query"}""", "api_key"),
      ("HEL-1717 headers", """{"authType":"bearer","defaultHeaders":{"Accept":"application/xml"},"implicit":false}""", "bearer"),
      ("HEL-504 oauth2", """{"authType":"oauth2","oauthProvider":"google_sheets","defaultHeaders":{},"implicit":false}""", "oauth2")
    )

    verbatimBeforeBrand.foreach { case (label, raw, authType) =>
      s"read the pre-brand row '$label' with brand = None, and not add a brand key on re-encode" in {
        val parsed = ConnectorAuthShape.parse(raw)
        parsed.authType shouldBe authType
        parsed.brand shouldBe None
        ConnectorAuthShape.encode(parsed) should not include "brand"
      }
    }

    "round-trip a brand through encode -> parse" in {
      val shape = ConnectorAuthShape(authType = "oauth2", oauthProvider = Some("google_sheets"), brand = Some("google_sheets"))
      ConnectorAuthShape.encode(shape) should include("\"brand\":\"google_sheets\"")
      ConnectorAuthShape.parse(ConnectorAuthShape.encode(shape)) shouldBe shape
    }

    "read a brand only when it is a string" in {
      ConnectorAuthShape.parse("""{"authType":"bearer","brand":7}""").brand shouldBe None
      ConnectorAuthShape.parse("""{"authType":"bearer","brand":"acme"}""").brand shouldBe Some("acme")
    }
  }

  // HEL-1717 task 4.3: read-back of every existing row shape of `defaultHeaders`; one bad entry never drops the auth shape.
  "ConnectorAuthShape.parse defaultHeaders read-back (HEL-1717 D4)" should {

    "keep the auth shape and only the string entries when a header value is numeric" in {
      val parsed = ConnectorAuthShape.parse("""{"authType":"bearer","defaultHeaders":{"X-N":1,"X-S":"s"}}""")
      parsed.authType shouldBe "bearer"
      parsed.defaultHeaders shouldBe Map("X-S" -> "s")
    }

    "keep the api_key shape when defaultHeaders is null" in {
      val parsed = ConnectorAuthShape.parse("""{"authType":"api_key","apiKeyName":"X-K","apiKeyPlacement":"header","defaultHeaders":null}""")
      parsed.authType shouldBe "api_key"
      parsed.apiKeyName shouldBe Some("X-K")
      parsed.apiKeyPlacement shouldBe Some("header")
      parsed.defaultHeaders shouldBe Map.empty
    }

    "keep the auth shape when defaultHeaders is not an object" in {
      ConnectorAuthShape.parse("""{"authType":"bearer","defaultHeaders":["a"]}""").authType shouldBe "bearer"
      ConnectorAuthShape.parse("""{"authType":"bearer","defaultHeaders":"x"}""").defaultHeaders shouldBe Map.empty
    }

    "read an empty object and an absent key as no headers, keeping authType" in {
      ConnectorAuthShape.parse("""{"authType":"bearer","defaultHeaders":{}}""").defaultHeaders shouldBe Map.empty
      ConnectorAuthShape.parse("""{"authType":"bearer"}""").authType shouldBe "bearer"
    }

    "drop a null, boolean, nested-object or array entry and keep the string ones" in {
      val parsed = ConnectorAuthShape.parse("""{"authType":"bearer","defaultHeaders":{"A":null,"B":true,"C":{"x":1},"D":[1],"E":"ok"}}""")
      parsed.authType shouldBe "bearer"
      parsed.defaultHeaders shouldBe Map("E" -> "ok")
    }
  }
}
