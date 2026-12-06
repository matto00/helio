package com.helio.api.routes.auth

import com.helio.api._
import com.helio.services.auth.LoginThrottle
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonLogCapture
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-499 D5 (4.5): `auth.login.failed` per failure, exactly one `auth.lockout` with the raw email, and logs that mask it. */
class LoginLockoutAuditSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with LoginLockoutRoutesSupport {

  "the 5th failed login for an email" should {
    "write one auth.lockout audit event with the raw email, after 5 auth.login.failed, and a masked WARN" in {
      cleanDb()
      registerAndLogin("audit1@example.com")
      JsonLogCapture.withCapture(classOf[LoginThrottle].getName) { captured =>
        (1 to 5).foreach(_ => login("audit1@example.com", "wrong-password")._1 shouldBe 401)
        // a refused attempt writes no audit row
        login("audit1@example.com", "wrong-password")._1 shouldBe 429
        val actions = auditActions().filter(_._2.contains("audit1@example.com"))
        actions.count(_._1 == "auth.login.failed") shouldBe 5
        val lockouts = actions.filter(_._1 == "auth.lockout")
        lockouts should have size 1
        lockouts.head._2.parseJson.asJsObject.fields("identifier") shouldBe JsString("audit1@example.com")
        lockouts.head._2 should not include "password"

        val out = captured()
        out should include("a***@example.com")
        out should not include "audit1@example.com"
        out should not include "wrong-password"
      }
    }

    "write the lockout for an unknown email too" in {
      cleanDb()
      (1 to 5).foreach(_ => login("ghost@example.com", "wrong-password")._1 shouldBe 401)
      auditActions().count(r => r._1 == "auth.lockout" && r._2.contains("ghost@example.com")) shouldBe 1
    }

    "write the lockout with the account email when failed mfa/verify codes reach the maximum" in {
      cleanDb()
      val token = registerAndLogin("audit2@example.com")
      enableMfa(token)
      val ch = challengeFor("audit2@example.com")
      (1 to 5).foreach(_ => verify(ch, "000000")._1 shouldBe 401)
      val lockouts = auditActions().filter(r => r._1 == "auth.lockout" && r._2.contains("audit2@example.com"))
      lockouts should have size 1
      lockouts.head._2.parseJson.asJsObject.fields("identifier") shouldBe JsString("audit2@example.com")
    }
  }
}
