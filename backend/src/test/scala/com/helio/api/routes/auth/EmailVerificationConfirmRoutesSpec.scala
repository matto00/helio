package com.helio.api.routes.auth

import ch.qos.logback.classic.spi.{ILoggingEvent, IThrowableProxy}
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.api._
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-1715: the public confirm route, the beta gate, the welcome email and the token log-sink guard. */
class EmailVerificationConfirmRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with EmailVerificationRoutesSupport {

  private def registered(email: String): (String, String) = {
    cleanDb()
    val session = register(email)
    settle()
    (session, sender.lastToken.get)
  }

  private def codeOf(body: String): String = body.parseJson.asJsObject.fields("code").convertTo[String]

  "POST /api/auth/email-verification/confirm" should {
    "verify once and then say the link is used" in {
      val (session, raw) = registered("confirm-once@helio.test")
      val first          = confirmStatus(raw)
      first._1 shouldBe 200
      first._2.parseJson.asJsObject.fields("status") shouldBe JsString("verified")
      verifiedAt("confirm-once@helio.test") shouldBe defined
      me(session).emailVerification shouldBe Some("verified")
      val second = confirmStatus(raw)
      second._1 shouldBe 400
      codeOf(second._2) shouldBe "VERIFICATION_LINK_USED"
    }

    "send exactly one welcome email, only after verification" in {
      val (_, raw) = registered("welcome@helio.test")
      sender.sent should have size 1
      confirmStatus(raw)._1 shouldBe 200
      confirmStatus(raw)._1 shouldBe 400
      settle()
      sender.sent should have size 2
      sender.sent.last.text should include(s"$AppOriginValue/home")
      sender.sent.last.text should not include "token="
    }

    "let exactly one of two concurrent confirms win" in {
      val (_, raw) = registered("confirm-race@helio.test")
      val results  = await(Future.sequence((1 to 6).map(_ => Future(confirmStatus(raw)._1)(ExecutionContext.global))))
      results.count(_ == 200) shouldBe 1
      results.count(_ == 400) shouldBe 5
    }

    "refuse an expired link as EXPIRED, leaving the account unverified" in {
      val (_, raw) = registered("confirm-expired@helio.test")
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() - interval '1 second'"))
      val out = confirmStatus(raw)
      out._1 shouldBe 400
      codeOf(out._2) shouldBe "VERIFICATION_LINK_EXPIRED"
      verifiedAt("confirm-expired@helio.test") shouldBe None
    }

    "refuse a replaced link as EXPIRED while the link that replaced it still verifies" in {
      val (session, first) = registered("confirm-replaced@helio.test")
      await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
      Post("/api/auth/email-verification/send") ~> authed(session) ~> check { status shouldBe StatusCodes.NoContent }
      val second = sender.lastToken.get
      second should not be first
      val out = confirmStatus(first)
      out._1 shouldBe 400
      codeOf(out._2) shouldBe "VERIFICATION_LINK_EXPIRED"
      verifiedAt("confirm-replaced@helio.test") shouldBe None
      confirmStatus(second)._1 shouldBe 200
      verifiedAt("confirm-replaced@helio.test") shouldBe defined
    }

    "refuse an unknown token and a malformed body without echoing either" in {
      cleanDb()
      val bogus = "A" * 43
      val out   = confirmStatus(bogus)
      out._1 shouldBe 400
      codeOf(out._2) shouldBe "VERIFICATION_LINK_INVALID"
      out._2 should not include bogus
      val sneaky = "secret-token-value-123"
      Post("/api/auth/email-verification/confirm", HttpEntity(ContentTypes.`application/json`, s"""{"token": ["$sneaky"""")) ~> apiRoutes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[String] should not include sneaky
      }
    }

    "verify the token's account, not the signed-in one" in {
      val (_, rawB) = registered("confirm-b@helio.test")
      val sessionA  = register("confirm-a@helio.test")
      Post("/api/auth/email-verification/confirm", HttpEntity(ContentTypes.`application/json`, s"""{"token":"$rawB"}""")) ~> authed(sessionA) ~> check {
        status shouldBe StatusCodes.OK
      }
      verifiedAt("confirm-b@helio.test") shouldBe defined
      verifiedAt("confirm-a@helio.test") shouldBe None
    }

    "refuse a live reset_password token as INVALID without consuming it" in {
      val (_, _) = registered("confirm-xpurpose@helio.test")
      val uid    = userIdOf("confirm-xpurpose@helio.test")
      val raw    = "reset-" + ("B" * 40)
      await(db.run(sqlu"""INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, created_at, expires_at)
                          VALUES (${TokenHashing.sha256Hex(raw)}, $uid::uuid, 'reset_password', 'confirm-xpurpose@helio.test', now(), now() + interval '1 hour')"""))
      val out = confirmStatus(raw)
      out._1 shouldBe 400
      codeOf(out._2) shouldBe "VERIFICATION_LINK_INVALID"
      verifiedAt("confirm-xpurpose@helio.test") shouldBe None
      await(db.run(sql"SELECT consumed_at IS NULL FROM email_link_tokens WHERE purpose = 'reset_password'".as[Boolean].head)) shouldBe true
    }

    "change nothing on a GET" in {
      val (_, raw) = registered("confirm-get@helio.test")
      Get(s"/api/auth/email-verification/confirm?token=$raw") ~> apiRoutes ~> check { status should not be StatusCodes.OK }
      verifiedAt("confirm-get@helio.test") shouldBe None
    }

    // The owner allowlist is read from the environment by `ApiRoutes`, so the allowlisted-address case is proved with a configured
    // allowlist in `EmailVerificationOwnerAndWelcomeSpec`; here only the ordinary account is checked.
    "leave a verified password account on the free tier" in {
      val (session, raw) = registered("tier-free@helio.test")
      confirmStatus(raw)._1 shouldBe 200
      me(session).tier shouldBe "free"
    }
  }

  "The beta gate" should {
    "refuse request and redeem with 403 EMAIL_UNVERIFIED and consume nothing, then admit after verification" in {
      val (session, raw) = registered("beta-gate@helio.test")
      Post("/api/beta-access/request") ~> authed(session) ~> check {
        status shouldBe StatusCodes.Forbidden
        codeOf(responseAs[String]) shouldBe "EMAIL_UNVERIFIED"
      }
      Post("/api/beta-access/redeem", HttpEntity(ContentTypes.`application/json`, """{"code":"anything-at-all"}""")) ~> authed(session) ~> check {
        status shouldBe StatusCodes.Forbidden
        codeOf(responseAs[String]) shouldBe "EMAIL_UNVERIFIED"
      }
      confirmStatus(raw)._1 shouldBe 200
      Post("/api/beta-access/redeem", HttpEntity(ContentTypes.`application/json`, """{"code":"anything-at-all"}""")) ~> authed(session) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "No log line, audit row or response carries a raw token" should {
    "hold across register, send, confirm success, refusal and a failing sender" in {
      cleanDb()
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      root.addAppender(appender)
      try {
        val session = register("logsink@helio.test")
        settle()
        val raw1 = sender.lastToken.get
        await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
        Post("/api/auth/email-verification/send") ~> authed(session) ~> check { status shouldBe StatusCodes.NoContent }
        val raw2 = sender.lastToken.get
        confirmStatus(raw2)._1 shouldBe 200
        confirmStatus(raw2)._1 shouldBe 400
        confirmStatus(raw1)._1 shouldBe 400
        settle()
        // The confirm's audit row is written by a background future: wait for it, or the scan below could pass over an empty table.
        val userId = userIdOf("logsink@helio.test")
        awaitAuditCount(sql"SELECT count(*) FROM audit_events WHERE action = 'auth.email_verified' AND resource_id = $userId".as[Int].head, atLeast = 1) shouldBe 1
        val everything =appender.list.asScala.map(e => e.getFormattedMessage + Option(e.getThrowableProxy).map(_.getMessage).getOrElse("")).mkString("\n")
        val audit      = await(db.run(sql"SELECT coalesce(string_agg(metadata::text || action, ' '), '') FROM audit_events".as[String].head))
        Seq(raw1, raw2).foreach { r =>
          everything should not include r
          audit should not include r
        }
      } finally root.detachAppender(appender)
    }

    "hold when the provider rejects, does not answer usefully, fails its Future or throws, and for a malformed body holding a token" in {
      cleanDb()
      val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
      val appender = new ListAppender[ILoggingEvent]()
      appender.start()
      root.addAppender(appender)
      try {
        val tokens  = ArrayBuffer.empty[String]
        val session = register("logsink2@helio.test")
        settle()
        tokens += sender.lastToken.get
        Seq[RecordingEmailSender.Behavior](RecordingEmailSender.Reject, RecordingEmailSender.Unknown, RecordingEmailSender.Fail, RecordingEmailSender.Throw).foreach { b =>
          await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
          sender.behavior = b
          Post("/api/auth/email-verification/send") ~> authed(session) ~> check { status.intValue should be >= 200 }
          tokens += sender.lastToken.get
        }
        val sneaky = "malformed-body-token-" + ("Q" * 30)
        Post("/api/auth/email-verification/confirm", HttpEntity(ContentTypes.`application/json`, s"""{"token": ["$sneaky"""")) ~> apiRoutes ~> check {
          responseAs[String] should not include sneaky
        }
        sender.behavior = RecordingEmailSender.Accept
        // A confirm whose welcome send throws or fails must not log the token either.
        val (_, raw) = registered("logsink3@helio.test")
        sender.behavior = RecordingEmailSender.Throw
        confirmStatus(raw)._1 shouldBe 200
        sender.behavior = RecordingEmailSender.Accept
        settle()
        val everything = appender.list.asScala.map { e =>
          def chain(t: IThrowableProxy): String =
            if (t == null) "" else t.getMessage + " " + t.getStackTraceElementProxyArray.map(_.getSTEAsString).mkString(" ") + chain(t.getCause)
          e.getFormattedMessage + " " + chain(e.getThrowableProxy)
        }.mkString("\n")
        (tokens.toSeq :+ sneaky :+ raw).foreach(t => everything should not include t)
        everything should include("Welcome email was not sent")
      } finally root.detachAppender(appender)
    }
  }
}
