package com.helio.api.routes.auth

import com.helio.api._
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-604 task 2.10: a password reset revokes the ingest token of every webhook source of the account, in the reset's own transaction, and a
 *  token creation that started before it cannot outlive it. Written red first; HTTP and plain SQL only. */
class PasswordResetWebhookSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private val NewPassword = "a-brand-new-pass-9"

  override protected def featureFlagsFor: FeatureFlagResolver =
    FeatureFlagResolver.build(FeatureFlags.all, Some("webhookSource=free,beta,owner"), log = FeatureFlagLog.Silent)

  private def accountWithLink(email: String): (String, String) = {
    resetCleanDb()
    val session = verifiedAccount(email)
    requestReset(email).status shouldBe 202
    settle()
    (session, sender.lastResetToken.get)
  }

  private def createSource(session: String): String = {
    var id = ""
    Post("/api/sources", json("""{"name":"hook","type":"webhook","config":{}}""")) ~> authed(session) ~> check {
      status.intValue shouldBe 201
      id = responseAs[String].parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
    }
    id
  }

  private def mintStatus(session: String, id: String): (Int, Option[String]) = {
    var out: (Int, Option[String]) = null
    Post(s"/api/data-sources/$id/ingest-token") ~> authed(session) ~> check {
      val token = if (status.intValue == 201) Some(responseAs[String].parseJson.asJsObject.fields("token").convertTo[String]) else None
      out = (status.intValue, token)
    }
    out
  }

  private def deliver(id: String, token: String): Int = {
    var s = 0
    Post(s"/api/ingest/webhook/$id", json("""[{"a":1}]""")) ~> addHeader(Authorization(OAuth2BearerToken(token))) ~> apiRoutes ~> check { s = status.intValue }
    s
  }

  private def count(q: DBIO[Int]): Int = await(db.run(q))
  private def payloads(id: String): Int = count(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id".as[Int].head)
  private def tokens(id: String): Int   = count(sql"SELECT count(*) FROM webhook_ingest_tokens WHERE data_source_id = $id".as[Int].head)

  "A reset" should {
    "revoke the ingest token of every webhook source of the account, keep the rows, and leave other accounts' tokens" in {
      val (session, raw) = accountWithLink("w-own@example.test")
      val first          = createSource(session)
      val second         = createSource(session)
      val firstToken     = mintStatus(session, first)._2.get
      val secondToken    = mintStatus(session, second)._2.get
      val other          = verifiedAccount("w-other@example.test")
      val theirs         = createSource(other)
      val theirToken     = mintStatus(other, theirs)._2.get
      seedResetToken("w-own@example.test", raw)
      Vector(first -> firstToken, second -> secondToken, theirs -> theirToken).foreach { case (id, t) => deliver(id, t) shouldBe 200 }
      val userId = userIdOf("w-own@example.test")

      confirmReset(raw, NewPassword).status shouldBe 200
      settle()

      deliver(first, firstToken) shouldBe 401
      deliver(second, secondToken) shouldBe 401
      (tokens(first), tokens(second)) shouldBe ((0, 0))
      (payloads(first), payloads(second)) shouldBe ((1, 1))
      deliver(theirs, theirToken) shouldBe 200
      awaitAuditCount(sql"SELECT count(*) FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $userId".as[Int].head, atLeast = 1) shouldBe 1
      val meta = await(db.run(sql"SELECT metadata::text FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $userId".as[String].head)).parseJson.asJsObject
      meta.fields("webhookTokensRevoked") shouldBe JsNumber(2)
      val notice = sender.sent.filter(_.subject == "Your Helio password was changed")
      notice should have size 1
      notice.head.text should include("webhook")
      notice.head.text should include("401")
    }

    "change nothing when revoking the ingest tokens fails" in {
      val (session, raw) = accountWithLink("w-fail@example.test")
      val id             = createSource(session)
      val token          = mintStatus(session, id)._2.get
      await(db.run(sqlu"CREATE OR REPLACE FUNCTION hel604_reset_fail() RETURNS trigger AS $$$$ BEGIN RAISE EXCEPTION 'injected'; END $$$$ LANGUAGE plpgsql"))
      await(db.run(sqlu"CREATE TRIGGER hel604_reset_fail BEFORE DELETE ON webhook_ingest_tokens FOR EACH ROW EXECUTE FUNCTION hel604_reset_fail()"))
      try confirmReset(raw, NewPassword).status shouldBe 500
      finally await(db.run(sqlu"DROP TRIGGER hel604_reset_fail ON webhook_ingest_tokens"))
      login("w-fail@example.test", "password123").status shouldBe 200
      deliver(id, token) shouldBe 200
    }

    "leave no working token from a creation that was waiting while the session ended" in {
      val (session, _) = accountWithLink("w-race@example.test")
      val id           = createSource(session)
      val userId       = userIdOf("w-race@example.test")
      // Plays the reset: holds the users row as its UPDATE does, then ends the sessions and commits.
      val reset = db.source.createConnection()
      try {
        reset.setAutoCommit(false)
        reset.createStatement().execute(s"SELECT 1 FROM users WHERE id = '$userId' FOR UPDATE")
        val create = Route.toFunction(authed(session))(system.classicSystem)(Post(s"/api/data-sources/$id/ingest-token"))
        Thread.sleep(1500)
        create.isCompleted shouldBe false
        reset.createStatement().execute(s"DELETE FROM user_sessions WHERE user_id = '$userId'")
        reset.commit()
        Await.result(create, 20.seconds).status.intValue shouldBe 401
        tokens(id) shouldBe 0
      } finally reset.close()
    }
  }
}
