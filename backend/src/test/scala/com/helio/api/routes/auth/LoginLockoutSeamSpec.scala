package com.helio.api.routes.auth

import com.helio.api._
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-499 D7 (4.7), the server half of the lockout wire seam: the REAL login and mfa/verify routes, driven into a lock
 *  under a fixed clock, write exactly the committed `the files under shared-test-fixtures/auth-lockout` (`{status, retryAfter, body}`).
 *  The web client's LoginPage / MfaVerifyPage lockout tests read the same files. */
class LoginLockoutSeamSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with LoginLockoutRoutesSupport {

  private val dir = Paths.get("../shared-test-fixtures/auth-lockout")

  private def check(file: String, produced: (Int, Option[String], String, Boolean)): Unit = {
    val fx = Files.readString(dir.resolve(file)).parseJson.asJsObject
    withClue(s"$file status: ")(produced._1 shouldBe fx.fields("status").convertTo[Int])
    withClue(s"$file retryAfter: ")(produced._2 shouldBe Some(fx.fields("retryAfter").convertTo[String]))
    withClue(s"$file body differs from the committed fixture: ")(produced._3.parseJson shouldBe fx.fields("body"))
  }

  "the lockout wire (server half)" should {
    "write the login 429 as the committed fixture" in {
      cleanDb()
      registerAndLogin("seam1@example.com")
      (1 to 5).foreach(_ => login("seam1@example.com", "wrong-password")._1 shouldBe 401)
      check("login-locked.json", login("seam1@example.com", "password123"))
    }
    "write the mfa/verify 429 as the committed fixture" in {
      cleanDb()
      val token = registerAndLogin("seam2@example.com")
      val secret = enableMfa(token)
      val ch = challengeFor("seam2@example.com")
      (1 to 5).foreach(_ => verify(ch, "000000")._1 shouldBe 401)
      check("mfa-verify-locked.json", verify(ch, totpCodeFor(secret)))
    }
  }
}
