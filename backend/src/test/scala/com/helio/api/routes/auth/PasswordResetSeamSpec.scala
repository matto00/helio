package com.helio.api.routes.auth

import com.helio.api._
import com.helio.infrastructure.email.EmailProvider
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.JsonSchemaValidation
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1716, the server half of the password-reset wire seam: every body the REAL routes write equals its committed fixture under
 *  `shared-test-fixtures/password-reset` (`{status, body}`) and, where a schema exists, validates against it. The web client's tests
 *  read the same files. */
class PasswordResetSeamSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private val dir         = Paths.get("../shared-test-fixtures/password-reset")
  private val errorSchema = "auth/auth-error-response.schema.json"
  private val okSchema    = "auth/password-reset-status-response.schema.json"
  private val availSchema = "auth/password-reset-availability-response.schema.json"

  private def fixture(file: String): JsObject = Files.readString(dir.resolve(file)).parseJson.asJsObject

  private def matches(file: String, schema: Option[String], answer: Answer): Unit = {
    val fx = fixture(file)
    withClue(s"$file status: ")(answer.status shouldBe fx.fields("status").convertTo[Int])
    withClue(s"$file body: ")(answer.body.parseJson shouldBe fx.fields("body"))
    schema.foreach(s => JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(s), answer.body) shouldBe empty)
  }

  private def availability(routes: Route): Answer = {
    var out: Answer = null
    Get("/api/auth/password-reset/availability") ~> routes ~> check { out = answerOf(response, responseAs[String]) }
    out
  }

  "the password-reset wire (server half)" should {
    "write each request body as its committed fixture" in {
      resetCleanDb()
      matches("request-accepted.json", Some(okSchema), requestReset("seam-known@example.test"))
      matches("request-invalid-email.json", None, requestReset("not-an-address"))
      val bare = buildRoutes(EmailProvider(None, None))
      matches("request-unavailable.json", Some(errorSchema), requestReset("seam-known@example.test", bare))
    }

    "write each availability body as its committed fixture" in {
      matches("availability-true.json", Some(availSchema), availability(apiRoutes))
      matches("availability-false.json", Some(availSchema), availability(buildRoutes(EmailProvider(None, None))))
    }

    "write each confirm body as its committed fixture" in {
      resetCleanDb()
      verifiedAccount("seam-confirm@example.test")
      requestReset("seam-confirm@example.test"); settle()
      val raw = sender.lastResetToken.get
      matches("confirm-weak-password.json", None, confirmReset(raw, "x" * 72))
      matches("confirm-reset.json", Some(okSchema), confirmReset(raw, "a-brand-new-password"))
      matches("confirm-used.json", Some(errorSchema), confirmReset(raw, "another-new-password"))
      matches("confirm-invalid.json", Some(errorSchema), confirmReset("Z" * 43, "another-new-password"))
      seedResetToken("seam-confirm@example.test", "seam-expired-token-0000000000000000000000000")
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() - interval '1 second' WHERE consumed_at IS NULL"))
      matches("confirm-expired.json", Some(errorSchema), confirmReset("seam-expired-token-0000000000000000000000000", "another-new-password"))
    }
  }
}
