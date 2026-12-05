package com.helio.api.routes.auth

import com.helio.api._
import com.helio.services.auth.UserTierConfig
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.server.Directives
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-1856: Google sign-in is refused (nothing written, no session) when the email is unverified, absent or email-less, and
 *  when its email already belongs to another account. Each case is checked against the live users / sessions / audit tables,
 *  not just the response. */
class GoogleOAuthRefusalRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with Directives
    with JsonProtocols
    with GoogleOAuthRoutesSupport {

  private def code(body: String): String    = body.parseJson.asJsObject.fields("code").convertTo[String]
  private def users(where: String): Int     = sqlCount(sql"SELECT count(*) FROM users WHERE #$where")
  private def sessions(): Int               = sqlCount(sql"SELECT count(*) FROM user_sessions")
  private val ownerAllowlist                = UserTierConfig(Set("claimant@example.test"), UserTierConfig.DefaultBetaDailyMessageLimit)

  "an unverified or email-less Google sign-in" should {

    "be refused with 403 GOOGLE_EMAIL_UNVERIFIED for a NEW user, with no cookie, no user row and no session" in {
      cleanDb()
      val (st, body, cookie) = googleCallback(stubProfile("sub-unv", "claimant@example.test", Some(JsBoolean(false))), makeAuthService(ownerAllowlist))
      st shouldBe 403
      code(body) shouldBe "GOOGLE_EMAIL_UNVERIFIED"
      cookie shouldBe false
      users("lower(email) = 'claimant@example.test' OR google_id = 'sub-unv'") shouldBe 0
      users("true") shouldBe 0
      sessions() shouldBe 0
    }

    "be refused when the email_verified claim is absent" in {
      cleanDb()
      val (st, body, cookie) = googleCallback(stubProfile("sub-absent", "absent@example.test", None))
      st shouldBe 403
      code(body) shouldBe "GOOGLE_EMAIL_UNVERIFIED"
      cookie shouldBe false
      users("true") shouldBe 0
    }

    "be refused when the profile has no email, and never creates a synthetic google:<sub>@helio.invalid row" in {
      cleanDb()
      val noEmail            = googleProfileFormat.read(JsObject("sub" -> JsString("sub-noemail"), "email_verified" -> JsBoolean(true)))
      val (st, body, cookie) = googleCallback(noEmail)
      st shouldBe 403
      code(body) shouldBe "GOOGLE_EMAIL_UNVERIFIED"
      cookie shouldBe false
      users("email LIKE 'google:%@helio.invalid' OR google_id = 'sub-noemail'") shouldBe 0
      users("true") shouldBe 0
    }

    "be refused for a RETURNING google_id user, leaving avatar_url and tier unchanged and issuing no session" in {
      cleanDb()
      val first = googleCallback(googleProfileFormat.read(JsObject(
        "sub" -> JsString("sub-ret"), "email" -> JsString("claimant@example.test"), "email_verified" -> JsBoolean(true), "picture" -> JsString("https://pic/a1"))))
      first._1 shouldBe 200
      val sessionsBefore = sessions()
      sessionsBefore shouldBe 1
      val (st, body, cookie) = googleCallback(
        googleProfileFormat.read(JsObject(
          "sub" -> JsString("sub-ret"), "email" -> JsString("claimant@example.test"), "email_verified" -> JsBoolean(false), "picture" -> JsString("https://pic/a2"))),
        makeAuthService(ownerAllowlist))
      st shouldBe 403
      code(body) shouldBe "GOOGLE_EMAIL_UNVERIFIED"
      cookie shouldBe false
      users("google_id = 'sub-ret' AND avatar_url = 'https://pic/a1' AND tier = 'free'") shouldBe 1
      sessions() shouldBe sessionsBefore
    }
  }

  "a verified Google sign-in for an email another account holds" should {

    "be refused 409 EMAIL_REGISTERED_WITH_PASSWORD for a password account (case-variant email), writing nothing" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), 'shared@example.test', 'hash-x')"))
      val (st, body, cookie) = googleCallback(stubProfile("sub-collide", "Shared@Example.test", Some(JsBoolean(true))))
      st shouldBe 409
      code(body) shouldBe "EMAIL_REGISTERED_WITH_PASSWORD"
      cookie shouldBe false
      users("true") shouldBe 1
      users("email = 'shared@example.test' AND google_id IS NULL AND password_hash = 'hash-x'") shouldBe 1
      sessions() shouldBe 0
    }

    "be refused 409 EMAIL_REGISTERED_WITH_OTHER_GOOGLE when another google_id holds the email, leaving that row unchanged" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, google_id, avatar_url) VALUES (gen_random_uuid(), 'other@example.test', 'sub-first', 'https://pic/first')"))
      val (st, body, cookie) = googleCallback(stubProfile("sub-second", "Other@Example.test", Some(JsBoolean(true))))
      st shouldBe 409
      code(body) shouldBe "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"
      cookie shouldBe false
      users("true") shouldBe 1
      users("google_id = 'sub-first' AND avatar_url = 'https://pic/first' AND tier = 'free'") shouldBe 1
      sessions() shouldBe 0
    }
  }

  "a refused Google sign-in (HEL-1856 audit)" should {

    "write exactly one auth.login.failed row with {identifier, reason}, a null actor and no token or sub" in {
      cleanDb()
      await(db.run(sqlu"INSERT INTO users (id, email, password_hash) VALUES (gen_random_uuid(), 'audit-shared@example.test', 'hash-x')"))
      val service = makeAuthService(withAudit = true)
      val noEmail = googleProfileFormat.read(JsObject("sub" -> JsString("sub-audit-noemail"), "email_verified" -> JsBoolean(true)))
      val cases = Seq(
        (stubProfile("sub-audit-unv", "audit-unv@example.test", Some(JsBoolean(false))), "audit-unv@example.test", "GOOGLE_EMAIL_UNVERIFIED"),
        (noEmail, "", "GOOGLE_EMAIL_UNVERIFIED"),
        (stubProfile("sub-audit-pw", "Audit-Shared@Example.test", Some(JsBoolean(true))), "audit-shared@example.test", "EMAIL_REGISTERED_WITH_PASSWORD")
      )
      cases.foreach { case (profile, identifier, reason) =>
        val before = allAuditRows().size
        googleCallback(profile, service)._1 should (be(403) or be(409))
        val deadline = System.nanoTime() + 3000000000L
        while (allAuditRows().size == before && System.nanoTime() < deadline) Thread.sleep(25)
        Thread.sleep(150)
        val fresh = allAuditRows()
        withClue(s"$reason / '$identifier': ")(fresh.size shouldBe (before + 1))
        val row = fresh.filter(r => r.action == "auth.login.failed" && r.metadata.asJsObject.fields.get("identifier").contains(JsString(identifier)) &&
          r.metadata.asJsObject.fields.get("reason").contains(JsString(reason))).last
        row.actorUserId shouldBe None
        row.metadata.asJsObject.fields.keySet shouldBe Set("identifier", "reason")
        row.metadata.compactPrint should not include "sub-audit"
      }
      allAuditRows().filter(r => r.action == "auth.register" || r.action == "auth.login").size shouldBe 0
    }
  }
}
