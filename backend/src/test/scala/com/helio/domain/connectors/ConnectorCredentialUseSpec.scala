package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

class ConnectorCredentialUseSpec extends AnyWordSpec with Matchers {

  private def cfg(authType: Option[JsValue]): JsObject = JsObject(authType.map("authType" -> _).toMap)

  "namesSecretFreeKind" should {
    "be true only for an authType that is exactly none or oauth2" in {
      Seq("none", "oauth2").foreach(k => ConnectorCredentialUse.namesSecretFreeKind(cfg(Some(JsString(k)))) shouldBe true)
    }
    "be false for a missing key, an unknown or non-string value, or a secret-using kind" in {
      Seq(None, Some(JsString("Bearer")), Some(JsString("none ")), Some(JsString("")), Some(JsNull), Some(JsNumber(1)), Some(JsString("bearer")), Some(JsString("api_key")))
        .foreach(v => ConnectorCredentialUse.namesSecretFreeKind(cfg(v)) shouldBe false)
    }
  }
}
