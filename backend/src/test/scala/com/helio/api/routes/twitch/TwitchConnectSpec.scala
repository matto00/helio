package com.helio.api.routes.twitch

import ch.qos.logback.classic.Level
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.testsupport.RootLogCapture
import com.helio.testsupport.twitch.TwitchFixture
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods}
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.Future

/** HEL-2257 task 5.1: the consent flow over the real route tree. */
class TwitchConnectSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private def status(session: String = "s-a"): JsObject = get("/api/twitch/oauth", session).json

  "connecting Twitch" should {
    "ask for the one scope with state, PKCE S256 and force_verify" in {
      val q = startFlow()
      q("scope") shouldBe "moderator:read:followers"
      q("code_challenge_method") shouldBe "S256"
      q("force_verify") shouldBe "true"
      q("response_type") shouldBe "code"
      q("client_id") shouldBe fake.ClientId
      q("state") should not be empty
      q("code_challenge") should not be empty
    }

    "store an encrypted grant and report the channel" in {
      connect()
      status().fields("connected") shouldBe JsTrue
      status().fields("login") shouldBe JsString("streamer_one")
      count("twitch_grants") shouldBe 1
      sql(sql"SELECT name FROM connector_credentials ORDER BY name".as[String]) shouldBe Vector("twitch:access", "twitch:refresh")
    }

    "redirect with no-store and no-referrer" in {
      val state  = startFlow()("state")
      val answer = send(request(HttpMethods.GET, s"/api/twitch/oauth/callback?code=${fake.GoodCode}&state=$state"))
      answer.status shouldBe 302
      answer.headers("cache-control") should include("no-store")
      answer.headers("referrer-policy") shouldBe "no-referrer"
    }

    "store nothing when the user declines" in {
      val state = startFlow()("state")
      callback(state, extra = "&error=access_denied") shouldBe "access_denied"
      count("twitch_grants") shouldBe 0
    }

    "store nothing when the scope is missing" in {
      fake.grantedScopes = Vector.empty
      callback(startFlow()("state")) shouldBe "scope_not_granted"
      count("twitch_grants") shouldBe 0
      count("connector_credentials") shouldBe 0
    }

    "store nothing when the token belongs to another client" in {
      fake.validateClientId = "someone-else"
      callback(startFlow()("state")) shouldBe "exchange_failed"
      count("twitch_grants") shouldBe 0
    }

    "refuse an unknown, expired, reused or foreign state without calling Twitch" in {
      callback("deadbeef") shouldBe "invalid_state"
      val expired = startFlow()("state")
      sql(sqlu"UPDATE twitch_grant_states SET expires_at = now() - interval '1 second'")
      callback(expired) shouldBe "invalid_state"
      callback(startFlow("s-b")("state")) shouldBe "invalid_state"
      fake.seen shouldBe empty
      val once = startFlow()("state")
      callback(once) shouldBe "connected"
      callback(once) shouldBe "invalid_state"
    }

    "answer signed_out without a session" in {
      callback(startFlow()("state"), session = None) shouldBe "signed_out"
      count("twitch_grants") shouldBe 0
    }

    "name its own callback when the session lookup fails" in {
      val (status, logs) = RootLogCapture.during(callback("s", session = Some("broken-session")), Level.WARN)
      status shouldBe "unavailable"
      logs.filter(_.startsWith("Session lookup failed")) shouldBe
        Vector("Session lookup failed on the Twitch callback (java.lang.RuntimeException)")
    }

    "refuse a personal access token on start" in {
      val pat = "helio_pat_hel2257test"
      sql(sqlu"""INSERT INTO api_tokens (id, user_id, token_hash, name, created_at)
                 VALUES (gen_random_uuid(), $ownerA::uuid, ${TokenHashing.sha256Hex(pat)}, 'pat', now())""")
      val answer = send(request(HttpMethods.POST, "/api/twitch/oauth/start", None).addHeader(Authorization(OAuth2BearerToken(pat))))
      answer.status shouldBe 403
      answer.json.fields("code") shouldBe JsString("SESSION_REQUIRED")
      count("twitch_grant_states") shouldBe 0
    }

    "leave one grant and no orphan credential after two simultaneous first grants" in {
      val first  = startFlow()("state")
      val second = startFlow()("state")
      fake.tokenDelayMillis = 300
      def go(state: String) = sendF(request(HttpMethods.GET, s"/api/twitch/oauth/callback?code=${fake.GoodCode}&state=$state"))
      val answers = await(Future.sequence(Seq(go(first), go(second))))
      answers.map(_.headers("location").split("twitch=").last) shouldBe Seq("connected", "connected")
      count("twitch_grants") shouldBe 1
      count("connector_credentials") shouldBe 2
    }

    "replace the old credentials on reconnect" in {
      connect()
      fake.userId = "2002"; fake.login = "streamer_two"
      connect()
      status().fields("login") shouldBe JsString("streamer_two")
      count("connector_credentials") shouldBe 2
    }
  }

  "the grant status while the flag is off" should {
    def offRoutes() = buildRoutes(flags("twitchSource=none")).routes
    def viaOff(method: HttpMethod, uri: String, session: String = "s-a") =
      send(request(method, uri, Some(session)), Some(offRoutes()))
    def offStatus(session: String = "s-a"): JsObject = {
      val answer = viaOff(HttpMethods.GET, "/api/twitch/oauth", session)
      withClue(answer.body)(answer.status shouldBe 200)
      answer.json
    }

    "answer a connected user with the login and the channel id, sending Twitch nothing" in {
      connect()
      fake.requests.clear()
      val answer = offStatus()
      answer.fields("connected") shouldBe JsTrue
      answer.fields("login") shouldBe JsString("streamer_one")
      answer.fields("broadcasterId") shouldBe JsString("1001")
      fake.seen shouldBe empty
    }

    "answer a user who needs a reconnect with the login and the channel id" in {
      connect()
      sql(sqlu"UPDATE twitch_grants SET refresh_credential_id = NULL")
      fake.requests.clear()
      offStatus() shouldBe JsObject(
        "connected" -> JsFalse, "reconnectNeeded" -> JsTrue, "login" -> JsString("streamer_one"), "broadcasterId" -> JsString("1001")
      )
      fake.seen shouldBe empty
    }

    "answer a user who never connected with nothing, also on the free tier" in {
      val never = JsObject("connected" -> JsFalse, "reconnectNeeded" -> JsFalse)
      offStatus("s-c") shouldBe never
      get("/api/twitch/oauth", "s-c").json shouldBe never
    }

    "never answer another user's grant" in {
      connect()
      offStatus("s-b") shouldBe JsObject("connected" -> JsFalse, "reconnectNeeded" -> JsFalse)
    }

    "still refuse start, and store nothing from a callback" in {
      val state = startFlow()("state")
      val start = viaOff(HttpMethods.POST, "/api/twitch/oauth/start")
      start.status shouldBe 403
      start.json.fields("code") shouldBe JsString("FEATURE_OFF")
      val back = viaOff(HttpMethods.GET, s"/api/twitch/oauth/callback?code=${fake.GoodCode}&state=$state")
      back.headers("location") should endWith("twitch=unavailable")
      count("twitch_grants") shouldBe 0
      fake.seen shouldBe empty
    }
  }
}
