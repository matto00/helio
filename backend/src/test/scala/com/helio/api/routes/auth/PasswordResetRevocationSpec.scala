package com.helio.api.routes.auth

import com.helio.api._
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future, Promise}

/** HEL-1716 D6 (owner ruling 2026-12-16): a reset revokes every access token and MCP connection of the account, in the reset's own
 *  transaction. Written red first; everything goes through HTTP or plain SQL, so the spec needs no class the implementation adds. */
class PasswordResetRevocationSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with PasswordResetRoutesSupport {

  private val NewPassword = "a-brand-new-pass-9"

  /** A verified account with a live reset link requested through the real route. */
  private def accountWithLink(email: String): (String, String) = {
    resetCleanDb()
    val session = verifiedAccount(email)
    requestReset(email).status shouldBe 202
    settle()
    (session, sender.lastResetToken.get)
  }

  /** Mints a token through the real route; answers (id, raw). */
  private def mint(session: String, name: String): (String, String) = {
    var out: (String, String) = null
    Post("/api/tokens", json(s"""{"name":"$name"}""")) ~> authed(session) ~> check {
      status.intValue shouldBe 201
      val o = responseAs[String].parseJson.asJsObject
      out = (o.fields("id").convertTo[String], o.fields("token").convertTo[String])
    }
    out
  }

  /** What a bearer token gets from a PAT-readable route. */
  private def bearerStatus(raw: String): Int = {
    var s = 0
    Get("/api/tokens") ~> addHeader(Authorization(OAuth2BearerToken(raw))) ~> apiRoutes ~> check { s = status.intValue }
    s
  }

  private def count(q: DBIO[Int]): Int = await(db.run(q))
  private def tokenCount(email: String): Int = { val u = userIdOf(email); count(sql"SELECT count(*) FROM api_tokens WHERE user_id = $u::uuid".as[Int].head) }
  private def familyCount(email: String): Int = { val u = userIdOf(email); count(sql"SELECT count(*) FROM mcp_refresh_families WHERE user_id = $u::uuid".as[Int].head) }

  private def seedFamily(email: String, tokenId: String): Unit = {
    val u = userIdOf(email)
    await(db.run(sqlu"""INSERT INTO mcp_refresh_families (user_id, api_token_id, client_id_hash, resource, current_jti_hash, expires_at)
                        VALUES ($u::uuid, $tokenId::uuid, 'client-hash', 'https://mcp.example.test/mcp', 'jti-hash', now() + interval '30 days')"""))
  }

  /** Polls a condition for up to 10 s. */
  private def pollUntil(cond: => Boolean): Unit = {
    val deadline = System.currentTimeMillis() + 10000
    while (!cond && System.currentTimeMillis() < deadline) Thread.sleep(50)
    cond shouldBe true
  }

  "A reset" should {
    "revoke every access token of the account, scoped ones too, and every refresh family, and leave other accounts alone" in {
      val (session, raw) = accountWithLink("r-own@example.test")
      val (id1, pat1)    = mint(session, "plain")
      val (id2, pat2)    = mint(session, "scoped")
      await(db.run(sqlu"""UPDATE api_tokens SET scoped_pipeline_ids = '["p-1"]'::jsonb WHERE id = $id2::uuid"""))
      seedFamily("r-own@example.test", id1)
      val otherSession = verifiedAccount("r-other@example.test")
      val (otherId, otherPat) = mint(otherSession, "other")
      seedFamily("r-other@example.test", otherId)
      // verifiedAccount clears every link table row, so the first account gets a seeded link again.
      seedResetToken("r-own@example.test", raw)
      Seq(pat1, otherPat).foreach(bearerStatus(_) shouldBe 200)
      bearerStatus(pat2) shouldBe 403 // a scoped token is recognised and confined to its pipelines, not refused as unknown

      confirmReset(raw, NewPassword).status shouldBe 200

      bearerStatus(pat1) shouldBe 401
      bearerStatus(pat2) shouldBe 401
      tokenCount("r-own@example.test") shouldBe 0
      familyCount("r-own@example.test") shouldBe 0
      bearerStatus(otherPat) shouldBe 200
      tokenCount("r-other@example.test") shouldBe 1
      familyCount("r-other@example.test") shouldBe 1
      val after = authedLogin("r-own@example.test", NewPassword)
      Get("/api/tokens") ~> authed(after) ~> check { responseAs[String].parseJson shouldBe JsArray() }
    }

    "write the numbers revoked to the audit row, and no token value, hash or name" in {
      val (session, raw) = accountWithLink("r-audit@example.test")
      val (id1, pat1)    = mint(session, "secret-name-one")
      mint(session, "secret-name-two")
      seedFamily("r-audit@example.test", id1)
      val u = userIdOf("r-audit@example.test")
      confirmReset(raw, NewPassword).status shouldBe 200
      awaitAuditCount(sql"SELECT count(*) FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $u".as[Int].head, atLeast = 1) shouldBe 1
      val meta = await(db.run(sql"SELECT metadata::text FROM audit_events WHERE action = 'auth.password_reset' AND resource_id = $u".as[String].head)).parseJson.asJsObject
      meta.fields.keySet shouldBe
        Set("sessionsEnded", "accessTokensRevoked", "refreshFamiliesRevoked", "webhookTokensRevoked", "webhookSigningSecretsRevoked")
      meta.fields("accessTokensRevoked") shouldBe JsNumber(2)
      meta.fields("refreshFamiliesRevoked") shouldBe JsNumber(1)
      meta.fields("sessionsEnded") shouldBe JsNumber(1)
      meta.compactPrint should not include "secret-name"
      meta.compactPrint should not include pat1
    }

    "revoke nothing for a refused, expired, used, replaced or weak-password attempt" in {
      val (session, raw) = accountWithLink("r-refused@example.test")
      val (_, pat)       = mint(session, "keep")
      confirmReset(raw, "short").status shouldBe 400
      confirmReset(raw, " " * 10).status shouldBe 400
      confirmReset("Z" * 43, NewPassword).status shouldBe 400
      bearerStatus(pat) shouldBe 200
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() - interval '1 second'"))
      confirmReset(raw, NewPassword).status shouldBe 400
      bearerStatus(pat) shouldBe 200
      await(db.run(sqlu"UPDATE email_link_tokens SET expires_at = now() + interval '1 hour', consumed_at = now()"))
      confirmReset(raw, NewPassword).status shouldBe 400
      bearerStatus(pat) shouldBe 200
      tokenCount("r-refused@example.test") shouldBe 1
    }

    "leave a dashboard share link of the account working" in {
      val (session, raw) = accountWithLink("r-share@example.test")
      var dashId = ""
      Post("/api/dashboards", json("""{"name":"shared"}""")) ~> authed(session) ~> check {
        status.intValue shouldBe 201
        dashId = responseAs[String].parseJson.asJsObject.fields("id").convertTo[String]
      }
      var shareToken = ""
      Post(s"/api/dashboards/$dashId/share-tokens", json("{}")) ~> authed(session) ~> check {
        status.intValue shouldBe 201
        shareToken = responseAs[String].parseJson.asJsObject.fields("token").convertTo[String]
      }
      def anonymousStatus(): Int = { var s = 0; Get(s"/api/dashboards/$dashId/panels?token=$shareToken") ~> apiRoutes ~> check { s = status.intValue }; s }
      anonymousStatus() shouldBe 200
      confirmReset(raw, NewPassword).status shouldBe 200
      anonymousStatus() shouldBe 200
    }

    "change nothing when the token delete fails: password, sessions, link and tokens are all unchanged" in {
      val (session, raw) = accountWithLink("r-atomic@example.test")
      val (_, pat)       = mint(session, "keep")
      await(db.run(sqlu"""CREATE OR REPLACE FUNCTION hel1716_tok_fail() RETURNS trigger AS $$$$ BEGIN RAISE EXCEPTION 'hel1716 forced failure'; END $$$$ LANGUAGE plpgsql"""))
      await(db.run(sqlu"CREATE TRIGGER hel1716_tok_fail BEFORE DELETE ON api_tokens FOR EACH ROW EXECUTE FUNCTION hel1716_tok_fail()"))
      try confirmReset(raw, NewPassword).status should be >= 500
      finally await(db.run(sqlu"DROP TRIGGER hel1716_tok_fail ON api_tokens"))
      login("r-atomic@example.test", "password123").status shouldBe 200
      meStatus(session) shouldBe 200
      bearerStatus(pat) shouldBe 200
      tokenRows("r-atomic@example.test").map(_._2) shouldBe Vector(false)
      confirmReset(raw, NewPassword).status shouldBe 200
      bearerStatus(pat) shouldBe 401
    }

    "refuse a token creation that authenticated before the reset and inserts after it, and leave no token and no create audit row" in {
      val (session, raw) = accountWithLink("r-mint@example.test")
      val u              = userIdOf("r-mint@example.test")
      val created        = count(sql"SELECT count(*) FROM audit_events WHERE action = 'token.create' AND actor_user_id = $u::uuid".as[Int].head)
      // The "reset": holds the user row, ends the sessions, and commits 1.5 s later. The create authenticates against the still-visible session.
      val reset = db.run((sql"SELECT 1 FROM users WHERE id = $u::uuid FOR UPDATE".as[Int] andThen
        sqlu"DELETE FROM user_sessions WHERE user_id = $u::uuid" andThen DBIO.from(Future { Thread.sleep(1500); () })).transactionally)
      Thread.sleep(400)
      val late = Future { var s = 0; var body = ""; Post("/api/tokens", json("""{"name":"late"}""")) ~> authed(session) ~> check { s = status.intValue; body = responseAs[String] }; (s, body) }
      Await.result(reset, 10.seconds)
      val (s, body) = Await.result(late, 10.seconds)
      s shouldBe 401
      body should include("Unauthorized")
      tokenCount("r-mint@example.test") shouldBe 0
      Thread.sleep(500)
      count(sql"SELECT count(*) FROM audit_events WHERE action = 'token.create' AND actor_user_id = $u::uuid".as[Int].head) shouldBe created
      raw should not be empty
    }

    "not deadlock with a revoke that holds the token row: both commit" in {
      val (session, raw) = accountWithLink("r-lock@example.test")
      val (id, pat)      = mint(session, "contended")
      seedFamily("r-lock@example.test", id)
      // DELETE /api/tokens/:id in slow motion: token row first (held 2 s), then the delete, whose cascade takes the family row.
      val revoke = db.run((sql"SELECT 1 FROM api_tokens WHERE id = $id::uuid FOR UPDATE".as[Int] andThen DBIO.from(Future { Thread.sleep(2000); () }) andThen
        sqlu"DELETE FROM api_tokens WHERE id = $id::uuid").transactionally)
      Thread.sleep(300)
      val reset = Future(confirmReset(raw, NewPassword).status)
      Await.result(revoke, 20.seconds) shouldBe 1
      Await.result(reset, 20.seconds) shouldBe 200
      bearerStatus(pat) shouldBe 401
      tokenCount("r-lock@example.test") shouldBe 0
      familyCount("r-lock@example.test") shouldBe 0
    }

    "not deadlock a token create that passed the session check with a reset that holds the user row: the create commits, the reset revokes it" in {
      val (session, raw) = accountWithLink("r-cross@example.test")
      val key            = 7161601L
      // A BEFORE INSERT trigger parks the create after its locks are taken and before the insert's foreign-key check (an AFTER trigger on users).
      await(db.run(sqlu"""CREATE OR REPLACE FUNCTION hel1716_tok_wait() RETURNS trigger AS $$$$ BEGIN PERFORM pg_advisory_xact_lock(7161601); RETURN NEW; END $$$$ LANGUAGE plpgsql"""))
      await(db.run(sqlu"CREATE TRIGGER hel1716_tok_wait BEFORE INSERT ON api_tokens FOR EACH ROW EXECUTE FUNCTION hel1716_tok_wait()"))
      val release = Promise[Unit]()
      try {
        val holder = db.run((sql"SELECT pg_advisory_xact_lock($key)::text".as[String] andThen DBIO.from(release.future)).transactionally)
        Thread.sleep(300)
        val create = Future { var s = 0; Post("/api/tokens", json("""{"name":"crossing"}""")) ~> authed(session) ~> check { s = status.intValue }; s }
        // Wait until the create is parked in the trigger (it waits on the advisory lock), then start the reset and wait until the reset waits on a lock.
        def waiting(advisory: Boolean): Int = count(sql"""SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'
          AND ((wait_event = 'advisory') = $advisory)""".as[Int].head)
        pollUntil(waiting(advisory = true) == 1)
        val reset = Future(confirmReset(raw, NewPassword).status)
        pollUntil(waiting(advisory = false) >= 1)
        release.success(())
        Await.result(holder, 10.seconds)
        Await.result(create, 20.seconds) shouldBe 201
        Await.result(reset, 20.seconds) shouldBe 200
      } finally {
        if (!release.isCompleted) release.success(())
        await(db.run(sqlu"DROP TRIGGER hel1716_tok_wait ON api_tokens"))
      }
      tokenCount("r-cross@example.test") shouldBe 0
    }
  }

  private def authedLogin(email: String, password: String): String = {
    var t = ""
    Post("/api/auth/login", json(s"""{"email":"$email","password":"$password"}""")) ~> apiRoutes ~> check { t = sessionCookieValue(response) }
    t
  }
}
