package com.helio.api.routes.googlesheets

import ch.qos.logback.classic.Level
import com.helio.testsupport.RootLogCapture
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.BeforeAndAfterEach
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-492 tasks 5.9 and the C3/C5 constraints: who the callback treats as signed in, and that nothing else changes. */
class GoogleSheetsOAuthIdentitySpec extends AnyWordSpec with Matchers with GoogleSheetsGrantFixture with BeforeAndAfterEach {

  override def beforeEach(): Unit = cleanDb()

  private val signedOut = "https://app.helio.test/home?googleSheets=signed_out"

  "The callback identity" should {

    "redirect signed_out for a request with no cookie, consuming no state and never calling Google" in {
      val q = startFlow()
      Get(callbackPath(q("state"))) ~> routes ~> check {
        status shouldBe StatusCodes.Found
        header("Location").get.value() shouldBe signedOut
      }
      statesCount() shouldBe 1
      stub.exchangeCalls.size shouldBe 0
    }

    "redirect signed_out (never 401) for a stale cookie, consuming no state" in {
      val q = startFlow()
      Get(callbackPath(q("state"))).addHeader(sessionCookie(stale)) ~> routes ~> check {
        status shouldBe StatusCodes.Found
        header("Location").get.value() shouldBe signedOut
      }
      statesCount() shouldBe 1
      stub.exchangeCalls.size shouldBe 0
    }

    "ignore an Authorization header: a bearer token is not a session" in {
      val q = startFlow()
      Get(callbackPath(q("state"))).addHeader(bearer("helio_pat_whatever")) ~> routes ~> check {
        status shouldBe StatusCodes.Found
        header("Location").get.value() shouldBe signedOut
      }
    }

    "redirect unavailable, not signed_out, when the session lookup itself fails" in {
      val q = startFlow()
      val (_, logs) = RootLogCapture.during({
        Get(callbackPath(q("state"))).addHeader(sessionCookie(broken)) ~> routes ~> check {
          status shouldBe StatusCodes.Found
          header("Location").get.value() shouldBe "https://app.helio.test/home?googleSheets=unavailable"
        }
      }, Level.WARN)
      logs.filter(_.startsWith("Session lookup failed")) shouldBe
        Vector("Session lookup failed on the Google Sheets callback (java.lang.RuntimeException)")
      statesCount() shouldBe 1
    }

    "answer a fixed 503 JSON, with no redirect and no state consumed, when HELIO_APP_URL is unset" in {
      val q = startFlow()
      Get(callbackPath(q("state"))).addHeader(sessionCookie(sessionA)) ~> buildRoutes(origin = None) ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        header("Location") shouldBe None
        responseAs[String].parseJson.asJsObject.fields("code") shouldBe JsString("GOOGLE_SHEETS_UNAVAILABLE")
      }
      statesCount() shouldBe 1
      stub.exchangeCalls.size shouldBe 0
    }

    "apply the redirecting identity to the exact callback path only (a stale cookie elsewhere is still 401)" in {
      Get("/api/google-sheets/oauth/callback/extra").addHeader(sessionCookie(stale)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
      Get("/api/google-sheets/oauth/other").addHeader(sessionCookie(stale)) ~> routes ~> check {
        status shouldBe StatusCodes.Unauthorized
      }
    }
  }
}
