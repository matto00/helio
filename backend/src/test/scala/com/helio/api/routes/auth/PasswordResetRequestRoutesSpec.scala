package com.helio.api.routes.auth

import com.helio.api._
import com.helio.infrastructure.email.EmailProvider
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-1716 D1-D3: what a reset request answers and what each kind of account is sent. Written red first. */
class PasswordResetRequestRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private def mailTo(email: String) = sender.sent.filter(_.to == Seq(email))

  "POST /api/auth/password-reset/request" should {
    "answer 202 {status:requested} for a verified account, an unverified one, a Google-only one, an over-limit one and an unknown address, all alike" in {
      resetCleanDb()
      verifiedAccount("known@example.test")
      register("unverified@example.test"); settle()
      googleAccount("google@example.test")
      verifiedAccount("limited@example.test")
      requestReset("limited@example.test"); settle() // uses up the 60 s gap
      val answers = Seq("known@example.test", "unverified@example.test", "google@example.test", "limited@example.test", "nobody@example.test").map(requestReset(_))
      answers.foreach(_.status shouldBe 202)
      answers.foreach(_.body.parseJson shouldBe JsObject("status" -> JsString("requested")))
      answers.distinct should have size 1
      settle() // the five jobs above must finish before the next test's cleanDb() (they deadlocked it, HEL-1716 skeptic round 1)
    }

    "answer 400 for a malformed address and send nothing" in {
      resetCleanDb()
      requestReset("not-an-address").status shouldBe 400
      Post("/api/auth/password-reset/request", json("""{"nope":1}""")) ~> apiRoutes ~> check { status shouldBe StatusCodes.BadRequest }
      settle()
      sender.sent shouldBe empty
    }

    "answer 503 EMAIL_UNAVAILABLE for every address when email is not configured, and report availability from configuration" in {
      resetCleanDb()
      verifiedAccount("bare-known@example.test")
      val bare = buildRoutes(EmailProvider(None, None))
      val a    = requestReset("bare-known@example.test", bare)
      val b    = requestReset("bare-unknown@example.test", bare)
      a.status shouldBe 503
      a shouldBe b
      a.body.parseJson.asJsObject.fields("code") shouldBe JsString("EMAIL_UNAVAILABLE")
      Get("/api/auth/password-reset/availability") ~> bare ~> check { responseAs[String].parseJson shouldBe JsObject("available" -> JsBoolean(false)) }
      Get("/api/auth/password-reset/availability") ~> apiRoutes ~> check { responseAs[String].parseJson shouldBe JsObject("available" -> JsBoolean(true)) }
    }
  }

  "What each account is sent" should {
    "give a verified password account one reset link, stored only as a hash, without changing anything" in {
      resetCleanDb()
      val session = verifiedAccount("pw@example.test")
      requestReset("pw@example.test").status shouldBe 202
      settle()
      mailTo("pw@example.test") should have size 1
      val token = sender.lastResetToken.get
      mailTo("pw@example.test").head.text should include(s"$AppOriginValue/reset-password#token=$token")
      await(db.run(sql"SELECT count(*) FROM email_link_tokens WHERE token_hash = $token".as[Int].head)) shouldBe 0
      tokenRows("pw@example.test").map(_._1) shouldBe Vector("reset_password")
      login("pw@example.test", "password123").status shouldBe 200
      meStatus(session) shouldBe 200
    }

    "give an unverified password account its verification link and no reset link" in {
      resetCleanDb()
      register("unv@example.test"); settle()
      sender.reset()
      await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
      requestReset("unv@example.test").status shouldBe 202
      settle()
      mailTo("unv@example.test") should have size 1
      sender.lastResetToken shouldBe None
      sender.lastToken shouldBe defined
      mailTo("unv@example.test").head.text should include("before")
      mailTo("unv@example.test").head.text should include("ignore")
      tokenRows("unv@example.test").map(_._1).distinct shouldBe Vector("verify_email")
    }

    "give a Google-only account a sign-in-with-Google notice with no token and no way to add a password" in {
      resetCleanDb()
      googleAccount("g@example.test")
      requestReset("g@example.test").status shouldBe 202
      settle()
      mailTo("g@example.test") should have size 1
      mailTo("g@example.test").head.text should include(s"$AppOriginValue/login")
      mailTo("g@example.test").head.text should not include "token="
      sender.lastResetToken shouldBe None
      await(db.run(sql"SELECT count(*) FROM email_link_tokens WHERE consumed_at IS NULL AND superseded_at IS NULL".as[Int].head)) shouldBe 0
    }

    "give an account with both a password and Google a reset link" in {
      resetCleanDb()
      verifiedAccount("both@example.test")
      await(db.run(sqlu"UPDATE users SET google_id = 'sub-both' WHERE email = 'both@example.test'"))
      requestReset("both@example.test").status shouldBe 202
      settle()
      sender.lastResetToken shouldBe defined
    }

    "send nothing to an unknown address" in {
      resetCleanDb()
      requestReset("ghost@example.test").status shouldBe 202
      settle()
      sender.sent shouldBe empty
      await(db.run(sql"SELECT count(*) FROM email_link_tokens".as[Int].head)) shouldBe 0
    }

    "treat the address case-insensitively and trim it" in {
      resetCleanDb()
      verifiedAccount("mixed@example.test")
      requestReset("  Mixed@Example.TEST ").status shouldBe 202
      settle()
      sender.lastResetToken shouldBe defined
    }
  }

  "The per-account limit" should {
    "send once per 60 seconds and answer the second request alike" in {
      resetCleanDb()
      verifiedAccount("gap@example.test")
      val first  = requestReset("gap@example.test")
      settle()
      val second = requestReset("gap@example.test")
      settle()
      first shouldBe second
      mailTo("gap@example.test") should have size 1
    }

    "allow 3 links per rolling hour, and leave the newest one usable at the limit" in {
      resetCleanDb()
      verifiedAccount("cap@example.test")
      (1 to 4).foreach { _ =>
        await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
        requestReset("cap@example.test").status shouldBe 202
        settle()
      }
      mailTo("cap@example.test") should have size 3
      val newest = sender.lastResetToken.get
      confirmReset(newest, "brand-new-pass-1").status shouldBe 200
    }

    "not count a link the provider refused" in {
      resetCleanDb()
      verifiedAccount("refused@example.test")
      sender.behavior = RecordingEmailSender.Reject
      requestReset("refused@example.test"); settle()
      sender.behavior = RecordingEmailSender.Accept
      requestReset("refused@example.test"); settle()
      mailTo("refused@example.test") should have size 2
      tokenRows("refused@example.test") should have size 1
    }
  }

  "The per-address limit" should {
    "answer 429 with Retry-After on the 11th request in an hour, for any address, before the body is read" in {
      resetCleanDb()
      val routes = buildRoutes(configured, Map("RATE_LIMIT_TRUSTED_PROXY_HOPS" -> "1", "ANON_IP_RATE_LIMIT_PER_WINDOW" -> "100000"))
      val from   = RawHeader("X-Forwarded-For", "9.9.9.9, 198.51.100.7")
      (1 to 10).foreach { i =>
        Post("/api/auth/password-reset/request", json(s"""{"email":"ip$i@example.test"}""")).addHeader(from) ~> routes ~> check { status.intValue shouldBe 202 }
      }
      Post("/api/auth/password-reset/request", json("""{"email":""")).addHeader(from) ~> routes ~> check {
        status shouldBe StatusCodes.TooManyRequests
        header("Retry-After") shouldBe defined
      }
    }
  }
}
