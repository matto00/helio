package com.helio.api.routes.auth

import com.helio.api._
import com.helio.infrastructure.email.EmailProvider
import com.helio.api.http.SessionCookies
import com.helio.services.auth.VerificationSendError
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, Cookie, Host, OAuth2BearerToken, RawHeader}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-1715: sign-up issues one link; `POST /api/auth/email-verification/send` outcomes; the user payload state. */
class EmailVerificationSendRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with EmailVerificationRoutesSupport {

  private def send(token: String, routes: Route = apiRoutes): (Int, Option[String], String) = {
    var out: (Int, Option[String], String) = null
    Post("/api/auth/email-verification/send") ~> authed(token, routes) ~> check {
      out = (status.intValue, header("Retry-After").map(_.value), responseAs[String])
    }
    out
  }

  /** Ages every link of the user past the 60 s gap without touching the daily count. */
  private def ageLinks(email: String): Unit =
    await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes' WHERE user_id::text = ${userIdOf(email)}"))

  "Sign-up" should {
    "send exactly one link to the new address, built from the configured origin, and store only a hash" in {
      cleanDb()
      val session = register("signup-link@helio.test")
      settle()
      sender.sent should have size 1
      sender.sent.head.to shouldBe Seq("signup-link@helio.test")
      sender.sent.head.text should include(s"$AppOriginValue/verify-email#token=")
      val raw = sender.lastToken.get
      await(db.run(sql"SELECT count(*) FROM email_link_tokens WHERE token_hash = $raw".as[Int].head)) shouldBe 0
      me(session).emailVerification shouldBe Some("link_pending")
    }

    "ignore a forged Host / X-Forwarded-Host when building the link" in {
      cleanDb()
      Post("/api/auth/register", RegisterRequest("forged-host@helio.test", "password123", None))
        .addHeader(Host("evil.example")).addHeader(RawHeader("X-Forwarded-Host", "evil.example")) ~> apiRoutes ~> check {
        status shouldBe StatusCodes.Created
      }
      settle()
      sender.sent.head.text should include(s"$AppOriginValue/verify-email#token=")
      sender.sent.head.text should not include "evil.example"
    }

    "not mail any user-supplied text (hostile display name)" in {
      cleanDb()
      val hostile = "Click https://evil.example/pwn now"
      Post("/api/auth/register", RegisterRequest("hostile-name@helio.test", "password123", Some(hostile))) ~> apiRoutes ~> check {
        status shouldBe StatusCodes.Created
      }
      settle()
      sender.sent should have size 1
      sender.sent.head.subject should not include "evil.example"
      sender.sent.head.text should not include "evil.example"
      sender.sent.head.text should not include "Click"
    }

    "still succeed when the provider rejects, and leave state no_link" in {
      cleanDb()
      sender.behavior = RecordingEmailSender.Reject
      val session = register("signup-reject@helio.test")
      settle()
      me(session).emailVerification shouldBe Some("no_link")
    }

    "report unavailable and send nothing when email is not configured" in {
      cleanDb()
      val bare    = buildRoutes(EmailProvider(None, None))
      val session = register("signup-bare@helio.test", bare)
      settle()
      sender.sent shouldBe empty
      me(session, bare).emailVerification shouldBe Some("unavailable")
    }

    "report unavailable when the sender exists but no app origin is configured" in {
      cleanDb()
      val noOrigin = buildRoutes(EmailProvider(Some(sender), None))
      val session  = register("signup-noorigin@helio.test", noOrigin)
      settle()
      sender.sent shouldBe empty
      me(session, noOrigin).emailVerification shouldBe Some("unavailable")
    }

    "return 201 before a slow provider answers" in {
      cleanDb()
      sender.behavior = RecordingEmailSender.Never
      register("signup-slow@helio.test")
    }

    "send no email to the holder of a duplicate address" in {
      cleanDb()
      register("dup@helio.test")
      settle()
      sender.reset()
      Post("/api/auth/register", RegisterRequest("dup@helio.test", "password123", None)) ~> apiRoutes ~> check { status shouldBe StatusCodes.Conflict }
      settle()
      sender.sent shouldBe empty
    }
  }

  "POST /api/auth/email-verification/send" should {
    "answer 204 and mail a link, superseding the earlier one" in {
      cleanDb()
      val session = register("send-ok@helio.test")
      settle()
      ageLinks("send-ok@helio.test")
      send(session)._1 shouldBe 204
      sender.sent should have size 2
      tokenRows("send-ok@helio.test").count(_._3) shouldBe 1
    }

    "answer 429 with Retry-After inside 60 seconds and send nothing" in {
      cleanDb()
      val session = register("send-429@helio.test")
      settle()
      val (code, retry, body) = send(session)
      code shouldBe 429
      retry.map(_.toInt).exists(_ > 0) shouldBe true
      body should include("seconds")
      sender.sent should have size 1
    }

    "cap at 5 links in 24 hours" in {
      cleanDb()
      val session = register("send-cap@helio.test")
      settle()
      (1 to 4).foreach { _ => ageLinks("send-cap@helio.test"); send(session)._1 shouldBe 204 }
      ageLinks("send-cap@helio.test")
      val (code, retry, body) = send(session)
      code shouldBe 429
      retry.map(_.toLong).exists(_ > 3600) shouldBe true
      val message = body.parseJson.asJsObject.fields("message").convertTo[String]
      message should fullyMatch regex """You have requested the most verification links allowed for now\. Try again in \d+ hours\."""
      message should not include "recently"
      message should not include "seconds"
    }

    "word a wait of a few minutes in minutes, not seconds" in {
      VerificationSendError.TooSoon(60).message should include("60 seconds")
      VerificationSendError.TooSoon(75).message should not include "recently"
      VerificationSendError.TooSoon(75).message should include("2 minutes")
      VerificationSendError.TooSoon(300).message should include("5 minutes")
      VerificationSendError.TooSoon(7200).message should include("2 hours")
    }

    "answer 409 ALREADY_VERIFIED for a verified user" in {
      cleanDb()
      val session = register("send-verified@helio.test")
      markVerified("send-verified@helio.test")
      val (code, _, body) = send(session)
      code shouldBe 409
      body.parseJson.asJsObject.fields("code") shouldBe JsString("ALREADY_VERIFIED")
    }

    "answer 503 when email is unavailable" in {
      cleanDb()
      val bare    = buildRoutes(EmailProvider(None, None))
      val session = register("send-503@helio.test", bare)
      send(session, bare)._1 shouldBe 503
    }

    "refuse a PAT caller with 403 and write nothing" in {
      cleanDb()
      val session = register("send-pat@helio.test")
      settle()
      var pat = ""
      Post("/api/tokens", HttpEntity(ContentTypes.`application/json`, """{"name":"verification-pat"}""")) ~> authed(session) ~> check {
        status shouldBe StatusCodes.Created
        pat = responseAs[String].parseJson.asJsObject.fields("token").convertTo[String]
      }
      val before = tokenRows("send-pat@helio.test").size
      Post("/api/auth/email-verification/send").addHeader(Authorization(OAuth2BearerToken(pat))) ~> apiRoutes ~> check { status shouldBe StatusCodes.Forbidden }
      tokenRows("send-pat@helio.test").size shouldBe before
      sender.sent should have size 1
    }

    "answer 502 for a rejection, discard the token, not count it, and keep the earlier link" in {
      cleanDb()
      val session = register("send-502@helio.test")
      settle()
      ageLinks("send-502@helio.test")
      sender.behavior = RecordingEmailSender.Reject
      send(session)._1 shouldBe 502
      tokenRows("send-502@helio.test") should have size 1
      tokenRows("send-502@helio.test").head._3 shouldBe false
      sender.behavior = RecordingEmailSender.Accept
      send(session)._1 shouldBe 204
    }

    "answer 502 (not 503) when the provider never answers within the deadline, keeping the new link live" in {
      cleanDb()
      val session = register("send-never@helio.test")
      settle()
      ageLinks("send-never@helio.test")
      sender.behavior = RecordingEmailSender.Never
      val (code, _, body) = send(session)
      code shouldBe 502
      body should include("may still arrive")
      tokenRows("send-never@helio.test").count(!_._3) shouldBe 2
    }

    "require the CSRF header" in {
      cleanDb()
      val session = register("send-csrf@helio.test")
      Post("/api/auth/email-verification/send").addHeader(Cookie(SessionCookies.Name -> session)) ~> apiRoutes ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }
  }

  "The user payload" should {
    "say no_link when the only link was rejected, link_pending once one is accepted, and verified once verified" in {
      cleanDb()
      sender.behavior = RecordingEmailSender.Reject
      val session = register("state-verified@helio.test")
      settle()
      me(session).emailVerification shouldBe Some("no_link")
      sender.behavior = RecordingEmailSender.Accept
      send(session)._1 shouldBe 204
      me(session).emailVerification shouldBe Some("link_pending")
      markVerified("state-verified@helio.test")
      me(session).emailVerification shouldBe Some("verified")
    }
  }
}
