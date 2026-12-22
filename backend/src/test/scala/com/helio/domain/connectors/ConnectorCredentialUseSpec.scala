package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

class ConnectorCredentialUseSpec extends AnyWordSpec with Matchers {

  private def cfg(authType: Option[JsValue]): JsObject = JsObject(authType.map("authType" -> _).toMap)

  "usesStoredSecret" should {
    "be true for bearer and api_key only" in {
      Seq("bearer", "api_key").foreach(ConnectorCredentialUse.usesStoredSecret(_) shouldBe true)
      Seq("none", "oauth2", "basic", "service_account", "", "Bearer").foreach(ConnectorCredentialUse.usesStoredSecret(_) shouldBe false)
    }
  }

  "retiresSecret" should {
    "retire bearer or api_key going explicitly to none or oauth2" in {
      for (old <- Seq("bearer", "api_key"); next <- Seq("none", "oauth2"))
        ConnectorCredentialUse.retiresSecret(s"""{"authType":"$old"}""", cfg(Some(JsString(next)))) shouldBe true
    }
    "keep the secret for a missing key, an unknown or non-string value, or a secret-using target" in {
      val stored = """{"authType":"bearer"}"""
      Seq(None, Some(JsString("Bearer")), Some(JsString("none ")), Some(JsNull), Some(JsNumber(1)), Some(JsString("bearer")), Some(JsString("api_key")))
        .foreach(v => ConnectorCredentialUse.retiresSecret(stored, cfg(v)) shouldBe false)
    }
    "never retire from a kind that stores no secret" in {
      Seq("""{"authType":"none"}""", """{"authType":"oauth2"}""", """{}""", "not json").foreach(
        ConnectorCredentialUse.retiresSecret(_, cfg(Some(JsString("none")))) shouldBe false
      )
    }
  }
}
