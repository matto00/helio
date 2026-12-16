package com.helio.api.routes.auth

import com.helio.api._
import com.helio.infrastructure.email.EmailProvider
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import com.helio.testsupport.JsonSchemaValidation
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-1715, the server half of the email-verification wire seam: every body the REAL routes write equals its committed fixture
 *  under `shared-test-fixtures/email-verification` (`{status, body}`) and validates against its schema. The web client's tests read
 *  the same files. */
class EmailVerificationSeamSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with EmailVerificationRoutesSupport {

  private val dir          = Paths.get("../shared-test-fixtures/email-verification")
  private val errorSchema  = "auth/auth-error-response.schema.json"
  private val okSchema     = "auth/email-verification-confirm-response.schema.json"

  private def fixture(file: String): JsObject = Files.readString(dir.resolve(file)).parseJson.asJsObject

  private def matches(file: String, schema: String, status: Int, body: String): Unit = {
    val fx = fixture(file)
    withClue(s"$file status: ")(status shouldBe fx.fields("status").convertTo[Int])
    withClue(s"$file body: ")(body.parseJson shouldBe fx.fields("body"))
    val compiled = JsonSchemaValidation.compile(schema)
    JsonSchemaValidation.validationErrors(compiled, body) shouldBe empty
  }

  private def send(session: String, routes: Route = apiRoutes): (Int, String, Option[String]) = {
    var out: (Int, String, Option[String]) = null
    Post("/api/auth/email-verification/send") ~> authed(session, routes) ~> check { out = (status.intValue, responseAs[String], header("Retry-After").map(_.value)) }
    out
  }

  private def age(email: String): Unit =
    await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes' WHERE user_id::text = ${userIdOf(email)}"))

  "the email-verification wire (server half)" should {
    "write each confirm body as its committed fixture" in {
      cleanDb()
      register("seam-confirm@helio.test"); settle()
      val raw = sender.lastToken.get
      val ok  = confirmStatus(raw)
      matches("confirm-verified.json", okSchema, ok._1, ok._2)
      val used = confirmStatus(raw)
      matches("confirm-used.json", errorSchema, used._1, used._2)
      val invalid = confirmStatus("Z" * 43)
      matches("confirm-invalid.json", errorSchema, invalid._1, invalid._2)
      cleanDb()
      register("seam-expired@helio.test"); settle()
      val rawExpired = sender.lastToken.get
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() - interval '1 second'"))
      val expired = confirmStatus(rawExpired)
      matches("confirm-expired.json", errorSchema, expired._1, expired._2)
    }

    "write each send refusal as its committed fixture" in {
      cleanDb()
      val session = register("seam-send@helio.test"); settle()
      val limited = send(session)
      matches("send-rate-limited.json", errorSchema, limited._1, limited._2.replaceAll("in \\d+ seconds", "in 45 seconds"))
      limited._3.map(_.toInt).exists(n => n > 0 && n <= 60) shouldBe true
      age("seam-send@helio.test")
      (1 to 4).foreach { _ => send(session)._1 shouldBe 204; age("seam-send@helio.test") }
      val capped = send(session)
      matches("send-daily-cap.json", errorSchema, capped._1, capped._2.replaceAll("in \\d+ hours", "in 23 hours"))
      capped._3.map(_.toLong).exists(_ > 3600) shouldBe true
      await(db.run(sqlu"DELETE FROM email_link_tokens WHERE user_id::text = ${userIdOf("seam-send@helio.test")}"))
      sender.behavior = RecordingEmailSender.Reject
      val rejected = send(session)
      matches("send-rejected.json", errorSchema, rejected._1, rejected._2)
      sender.behavior = RecordingEmailSender.Never
      val unknown = send(session)
      matches("send-unknown.json", errorSchema, unknown._1, unknown._2)
      markVerified("seam-send@helio.test")
      val verified = send(session)
      matches("send-already-verified.json", errorSchema, verified._1, verified._2)
    }

    "write the unavailable and beta-unverified bodies as their committed fixtures" in {
      cleanDb()
      val bare    = buildRoutes(EmailProvider(None, None))
      val session = register("seam-bare@helio.test", bare)
      val out     = send(session, bare)
      matches("send-unavailable.json", errorSchema, out._1, out._2)
      var beta: (Int, String) = null
      Post("/api/beta-access/redeem", HttpEntity(ContentTypes.`application/json`, """{"code":"whatever-code"}""")) ~> authed(session, bare) ~> check {
        beta = (status.intValue, responseAs[String])
      }
      matches("beta-email-unverified.json", errorSchema, beta._1, beta._2)
    }

    "report only states the fixture lists" in {
      val states = fixture("user-states.json").fields("states").convertTo[Seq[String]]
      states should contain allOf ("verified", "link_pending", "no_link", "unavailable")
    }
  }
}
