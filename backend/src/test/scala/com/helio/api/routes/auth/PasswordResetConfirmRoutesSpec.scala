package com.helio.api.routes.auth

import com.helio.api._
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testkit.{HelioRouteTest, RecordingEmailSender}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-1716 D5, D6, D7: using a reset link. Written red first. */
class PasswordResetConfirmRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private val NewPassword = "a-brand-new-pass-9"

  /** Every audit write lands 1.5 s late (the answer itself takes about 300 ms after the audit call), so a test that reads the table
   *  straight after the answer fails on every run. */
  override protected def auditAppendDelayMillis: Long = 1500L

  private def codeOf(a: Answer): String = a.body.parseJson.asJsObject.fields("code").convertTo[String]

  /** A verified account with a live reset link requested through the real route. */
  private def accountWithLink(email: String): (String, String) = {
    resetCleanDb()
    val session = verifiedAccount(email)
    requestReset(email).status shouldBe 202
    settle()
    (session, sender.lastResetToken.get)
  }

  "POST /api/auth/password-reset/confirm" should {
    "set the new password, answer 200 {status:reset} with no cookie, and make the old password stop working" in {
      val (_, raw) = accountWithLink("c-ok@example.test")
      var cookie   = false
      Post("/api/auth/password-reset/confirm", json(s"""{"token":"$raw","password":"$NewPassword"}""")) ~> apiRoutes ~> check {
        status.intValue shouldBe 200
        responseAs[String].parseJson shouldBe JsObject("status" -> JsString("reset"))
        cookie = header("Set-Cookie").isDefined
      }
      cookie shouldBe false
      login("c-ok@example.test", NewPassword).status shouldBe 200
      login("c-ok@example.test", "password123").status shouldBe 401
    }

    "refuse a password that breaks the sign-up rules with 400 and leave the link usable" in {
      val (_, raw) = accountWithLink("c-weak@example.test")
      confirmReset(raw, "short").status shouldBe 400
      confirmReset(raw, "x" * 72).status shouldBe 400
      tokenRows("c-weak@example.test").map(_._2) shouldBe Vector(false)
      confirmReset(raw, NewPassword).status shouldBe 200
    }

    "refuse a blank password (sign-up refuses it too) with 400, leaving the link unspent, the old password and the sessions alive" in {
      val (session, raw) = accountWithLink("c-blank@example.test")
      Seq(" " * 10, "\t" * 9, " " * 71).foreach(blank => confirmReset(raw, blank).status shouldBe 400)
      tokenRows("c-blank@example.test").map(_._2) shouldBe Vector(false)
      meStatus(session) shouldBe 200
      login("c-blank@example.test", "password123").status shouldBe 200
      Post("/api/auth/register", json("""{"email":"c-blank-reg@example.test","password":"          "}""")) ~> apiRoutes ~> check {
        status.intValue shouldBe 400
        responseAs[String] should include("email and password are required")
      }
      confirmReset(raw, NewPassword).status shouldBe 200
    }

    "say USED for a spent link, EXPIRED for an expired or replaced one, INVALID for a tampered or unknown one, and change nothing" in {
      val (_, raw) = accountWithLink("c-codes@example.test")
      confirmReset(raw, NewPassword).status shouldBe 200
      val used = confirmReset(raw, "another-new-pass-1")
      used.status shouldBe 400
      codeOf(used) shouldBe "RESET_LINK_USED"
      login("c-codes@example.test", NewPassword).status shouldBe 200

      val (_, old) = accountWithLink("c-exp@example.test")
      await(db.run(sqlu"UPDATE email_link_tokens SET created_at = created_at - interval '2 minutes'"))
      requestReset("c-exp@example.test"); settle()
      val newer = sender.lastResetToken.get
      newer should not be old
      codeOf(confirmReset(old, NewPassword)) shouldBe "RESET_LINK_EXPIRED"
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() - interval '1 second'"))
      codeOf(confirmReset(newer, NewPassword)) shouldBe "RESET_LINK_EXPIRED"
      login("c-exp@example.test", "password123").status shouldBe 200

      codeOf(confirmReset(newer.dropRight(1) + (if (newer.last == 'A') "B" else "A"), NewPassword)) shouldBe "RESET_LINK_INVALID"
      codeOf(confirmReset("", NewPassword)) shouldBe "RESET_LINK_INVALID"
      codeOf(confirmReset("Z" * 200, NewPassword)) shouldBe "RESET_LINK_INVALID"
    }

    "let exactly one of two simultaneous uses win, and that password is the one that works" in {
      val (_, raw) = accountWithLink("c-race@example.test")
      val results  = await(Future.sequence(Seq("race-pass-one-11", "race-pass-two-22").map(p => Future((p, confirmReset(raw, p).status))(ExecutionContext.global))))
      results.count(_._2 == 200) shouldBe 1
      results.count(_._2 == 400) shouldBe 1
      val winner = results.find(_._2 == 200).get._1
      login("c-race@example.test", winner).status shouldBe 200
      login("c-race@example.test", results.find(_._2 == 400).get._1).status shouldBe 401
    }

    "keep purposes apart in both directions" in {
      resetCleanDb()
      val session = register("c-mix@example.test"); settle()
      val verifyRaw = sender.lastToken.get
      markVerified("c-mix@example.test")
      seedResetToken("c-mix@example.test", "seeded-reset-token-for-mixing-0000000000000")
      codeOf(confirmReset(verifyRaw, NewPassword)) shouldBe "RESET_LINK_INVALID"
      confirmStatus("seeded-reset-token-for-mixing-0000000000000")._1 shouldBe 400
      verifiedAt("c-mix@example.test") shouldBe defined
      tokenRows("c-mix@example.test").count(r => r._1 == "reset_password" && !r._2) shouldBe 1
      tokenRows("c-mix@example.test").count(r => r._1 == "verify_email" && !r._2) shouldBe 1
      confirmReset("seeded-reset-token-for-mixing-0000000000000", NewPassword).status shouldBe 200
      meStatus(session) shouldBe 401
    }
  }

  "A reset" should {
    "end every session of the user and only that user's" in {
      val (s1, raw) = accountWithLink("c-sess@example.test")
      val s2        = { var t = ""; Post("/api/auth/login", json("""{"email":"c-sess@example.test","password":"password123"}""")) ~> apiRoutes ~> check { t = sessionCookieValue(response) }; t }
      val other     = register("c-other@example.test")
      meStatus(s1) shouldBe 200
      meStatus(s2) shouldBe 200
      confirmReset(raw, NewPassword).status shouldBe 200
      meStatus(s1) shouldBe 401
      meStatus(s2) shouldBe 401
      meStatus(other) shouldBe 200
    }

    "spend every other live reset link of the account, superseded rows included, in the same transaction" in {
      val (_, raw) = accountWithLink("c-links@example.test")
      seedResetToken("c-links@example.test", "other-live-reset-token-0000000000000000000")
      await(db.run(sqlu"UPDATE email_link_tokens SET superseded_at = now() WHERE token_hash <> ${TokenHashing.sha256Hex(raw)}"))
      confirmReset(raw, NewPassword).status shouldBe 200
      tokenRows("c-links@example.test").map(_._2).distinct shouldBe Vector(true)
    }

    "leave password, sessions and link unchanged when a statement in the middle fails" in {
      val (s, raw) = accountWithLink("c-atomic@example.test")
      await(db.run(sqlu"""CREATE OR REPLACE FUNCTION hel1716_fail() RETURNS trigger AS $$$$ BEGIN RAISE EXCEPTION 'hel1716 forced failure'; END $$$$ LANGUAGE plpgsql"""))
      await(db.run(sqlu"CREATE TRIGGER hel1716_fail BEFORE DELETE ON user_sessions FOR EACH ROW EXECUTE FUNCTION hel1716_fail()"))
      try confirmReset(raw, NewPassword).status should be >= 500
      finally await(db.run(sqlu"DROP TRIGGER hel1716_fail ON user_sessions"))
      login("c-atomic@example.test", "password123").status shouldBe 200
      meStatus(s) shouldBe 200
      tokenRows("c-atomic@example.test").map(_._2) shouldBe Vector(false)
      confirmReset(raw, NewPassword).status shouldBe 200
    }

    "delete the pending MFA sign-in challenges of the user" in {
      val (_, raw) = accountWithLink("c-chal@example.test")
      seedMfa("c-chal@example.test", "backup-code-chal-1")
      val challenge = { var t = ""; login("c-chal@example.test", "password123").body.parseJson.asJsObject.fields.get("challengeToken").foreach(v => t = v.convertTo[String]); t }
      challenge should not be empty
      confirmReset(raw, NewPassword).status shouldBe 200
      var s = 0
      Post("/api/auth/mfa/verify", json(s"""{"challengeToken":"$challenge","code":"backup-code-chal-1"}""")) ~> apiRoutes ~> check { s = status.intValue }
      s shouldBe 401
    }
  }

  "A reset and MFA" should {
    "still ask for a code at the next sign-in, and leave the secret, enabled state, replay step and backup codes alone" in {
      val (_, raw) = accountWithLink("c-mfa@example.test")
      seedMfa("c-mfa@example.test", "backup-code-mfa-1")
      confirmReset(raw, NewPassword).status shouldBe 200
      val answer = login("c-mfa@example.test", NewPassword)
      answer.status shouldBe 200
      answer.body.parseJson.asJsObject.fields("mfaRequired") shouldBe JsBoolean(true)
      answer.headers.map(_._1) should not contain "set-cookie"
      val uid = userIdOf("c-mfa@example.test")
      await(db.run(sql"SELECT totp_secret, enabled, last_used_step FROM user_mfa WHERE user_id = $uid::uuid".as[(String, Boolean, Long)].head)) shouldBe (("JBSWY3DPEHPK3PXP", true, 7L))
      await(db.run(sql"SELECT count(*) FROM mfa_backup_codes WHERE user_id = $uid::uuid AND used_at IS NULL".as[Int].head)) shouldBe 1
    }
  }

  "A reset and the login lockout" should {
    def lockOut(email: String): Unit = {
      (1 to 5).foreach(_ => login(email, "wrong-password-x"))
      login(email, "password123").status shouldBe 429
    }

    "clear the lock of an account without MFA" in {
      val (_, raw) = accountWithLink("c-lock@example.test")
      lockOut("c-lock@example.test")
      confirmReset(raw, NewPassword).status shouldBe 200
      login("c-lock@example.test", NewPassword).status shouldBe 200
    }

    "leave the lock of an account with MFA alone" in {
      val (_, raw) = accountWithLink("c-lockmfa@example.test")
      seedMfa("c-lockmfa@example.test", "backup-code-lock-1")
      lockOut("c-lockmfa@example.test")
      confirmReset(raw, NewPassword).status shouldBe 200
      login("c-lockmfa@example.test", NewPassword).status shouldBe 429
    }

    "not be touched by merely requesting a reset" in {
      resetCleanDb()
      verifiedAccount("c-lockreq@example.test")
      lockOut("c-lockreq@example.test")
      requestReset("c-lockreq@example.test"); settle()
      login("c-lockreq@example.test", "password123").status shouldBe 429
    }
  }

  "The notice after a reset" should {
    "be one email without a token, saying tokens and apps were disconnected and share links still work, and be recorded in the audit log" in {
      val (_, raw) = accountWithLink("c-notice@example.test")
      sender.reset()
      val userId     = userIdOf("c-notice@example.test")
      val ownAudit   = sql"SELECT count(*) FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $userId".as[Int].head
      confirmReset(raw, NewPassword).status shouldBe 200
      settle()
      sender.sent should have size 1
      sender.sent.head.to shouldBe Seq("c-notice@example.test")
      sender.sent.head.text should not include "token="
      sender.sent.head.text should not include NewPassword
      sender.sent.head.text.toLowerCase should include("access token")
      sender.sent.head.text should include("was disconnected")
      sender.sent.head.text should include("Share links for your dashboards were not changed and keep working")
      // The reset URL follows the reset instruction directly; the share-link advice comes after the URL.
      sender.sent.head.text should include regex "(?s)reset your password again right away:\\s+\\S+/forgot-password\\s+Then review the share links"
      sender.sent.head.text should not include "are not affected"
      sender.sent.head.text should not include "revoke any access token"
      awaitAuditCount(ownAudit, atLeast = 1) shouldBe 1
    }

    "leave the answer 200 when the provider refuses it or never answers" in {
      Seq[RecordingEmailSender.Behavior](RecordingEmailSender.Reject, RecordingEmailSender.Never, RecordingEmailSender.Throw, RecordingEmailSender.Fail).foreach { b =>
        val (_, raw) = accountWithLink(s"c-notice-${b.toString.toLowerCase}@example.test")
        sender.behavior = b
        confirmReset(raw, NewPassword).status shouldBe 200
        sender.behavior = RecordingEmailSender.Accept
        login(s"c-notice-${b.toString.toLowerCase}@example.test", NewPassword).status shouldBe 200
      }
    }
  }
}
