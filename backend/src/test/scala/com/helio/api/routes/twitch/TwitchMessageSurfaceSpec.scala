package com.helio.api.routes.twitch

import com.helio.services.twitch.TwitchHttp
import com.helio.testsupport.twitch.{FakeReply, TwitchFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID

/** HEL-2257 tasks 5.4, 5.9 and 5.10: every message reaches a preview, a refresh, a run, a dry run and a step preview as written; the flag
 *  gates every read; disconnect and user deletion leave nothing. */
class TwitchMessageSurfaceSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private val RevokedText =
    "Twitch access was revoked or expired. The source's owner can reconnect Twitch on the source's page, under Sources"

  private def pipelineOver(sourceId: String): (String, String) = {
    val body = JsObject(
      "name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId))),
      "steps" -> JsArray(JsObject("clientId" -> JsString("s1"), "type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(5)))),
      "outputs" -> JsArray(JsObject("nodeStepClientId" -> JsString("s1"), "kind" -> JsString("table"), "name" -> JsString("o")))
    )
    val answer = post("/api/pipelines", Some(body.compactPrint))
    withClue(answer.body)(answer.status shouldBe 201)
    val id   = answer.json.fields("id").asInstanceOf[JsString].value
    val step = sql(sql"SELECT id FROM pipeline_steps WHERE pipeline_id = $id".as[String].head)
    (id, step)
  }

  /** Puts the grant or the fake into the failing state, then checks the message on every surface. */
  private def surfaces(expectedStatus: Int, message: String)(break: () => Unit): Unit = {
    connect()
    val source           = createSource()
    val (pipeline, step) = pipelineOver(source)
    break()
    val direct = Seq(
      "preview"      -> preview(source),
      "refresh"      -> post(s"/api/sources/$source/refresh"),
      "dry run"      -> post(s"/api/pipelines/$pipeline/run?dry=true"),
      "step preview" -> get(s"/api/pipelines/$pipeline/steps/$step/preview")
    )
    direct.foreach { case (name, answer) =>
      withClue(s"$name: ${answer.body}") {
        answer.status shouldBe expectedStatus
        answer.body should include(message)
      }
    }
    post(s"/api/pipelines/$pipeline/run").status should not be 200
    val logs = sql(sql"SELECT error_log FROM pipeline_runs WHERE pipeline_id = $pipeline AND status = 'failed' AND error_log IS NOT NULL".as[String])
    logs should not be empty
    all(logs) should include(message)
  }

  "a Twitch message" should {
    "show for a revoked grant" in surfaces(422, RevokedText) { () =>
      fake.revokeAll(); expireAccess()
    }

    "show for a disconnected account" in surfaces(
      422,
      "Twitch is not connected. The source's owner can connect Twitch on the source's page, under Sources"
    ) { () =>
      send(request(HttpMethods.DELETE, "/api/twitch/oauth")).status shouldBe 204
    }

    "show for another connected account" in surfaces(
      422,
      "This source reads the Twitch channel streamer_one, but another Twitch account is connected. The source's owner can reconnect " +
        "Twitch as streamer_one on the source's page, under Sources"
    ) { () =>
      fake.userId = "2002"; fake.login = "streamer_two"; connect()
    }

    "tell an editor of a shared pipeline that the source's owner can reconnect" in {
      connect()
      val source           = createSource()
      val (pipeline, step) = pipelineOver(source)
      post(s"/api/pipelines/$pipeline/permissions", Some(s"""{"granteeId":"$ownerB","role":"editor"}""")).status shouldBe 201
      fake.revokeAll(); expireAccess()
      Seq(
        post(s"/api/pipelines/$pipeline/run?dry=true", session = "s-b"),
        get(s"/api/pipelines/$pipeline/steps/$step/preview", "s-b")
      ).foreach { answer =>
        withClue(answer.body) {
          answer.status shouldBe 422
          answer.body should include(RevokedText)
        }
      }
    }

    "name Add source when a create is refused for want of a grant" in {
      def refused(message: String): Unit = {
        val answer = post("/api/sources", Some(createBody("current_stream")))
        answer.status shouldBe 400
        answer.json.fields("message") shouldBe JsString(message)
      }
      refused("Twitch is not connected. Connect Twitch in Add source, under Twitch")
      connect()
      sql(sqlu"UPDATE twitch_grants SET refresh_credential_id = NULL")
      refused("Twitch access was revoked or expired. Reconnect Twitch in Add source, under Twitch")
      count("data_sources") shouldBe 0
    }

    "show for a rate limit" in surfaces(422, "Twitch is limiting how often Helio can read") { () =>
      fake.apiAlways = Some(FakeReply(429, "{}", Map("Ratelimit-Reset" -> (System.currentTimeMillis() / 1000 + 300).toString)))
    }

    "show for an outage" in surfaces(503, "Twitch is unavailable right now; try again shortly") { () =>
      fake.apiAlways = Some(FakeReply(500, "{}"))
    }

    "show for an unreadable answer" in surfaces(503, "Twitch sent an answer Helio could not read; try again shortly") { () =>
      fake.apiAlways = Some(FakeReply(200, "not json"))
    }

    "be carried by a create whose first read fails" in {
      connect()
      fake.apiAlways = Some(FakeReply(500, "{}"))
      val answer = post("/api/sources", Some(createBody("current_stream")))
      answer.status shouldBe 201
      answer.json.fields("fetchError") shouldBe JsString("Twitch is unavailable right now; try again shortly")
    }
  }

  "the flag off" should {
    "refuse create and connect with 403 and send Twitch nothing" in {
      Seq(
        post("/api/twitch/oauth/start", session = "s-c"),
        post("/api/sources", Some(createBody("current_stream")), "s-c"),
        post("/api/sources/infer", Some(createBody("current_stream")), "s-c"),
        post("/api/sources/test", Some(createBody("current_stream")), "s-c")
      ).foreach { answer =>
        answer.status shouldBe 403
        answer.body should include("FEATURE_OFF")
      }
      fake.seen shouldBe empty
      get("/api/connector-brands", "s-c").body should not include "\"twitch\""
      get("/api/connector-brands", "s-a").body should include("\"twitch\"")
    }

    "refuse every read of an existing source, keep its rows and allow disconnect" in {
      connect()
      val source           = createSource()
      val (pipeline, step) = pipelineOver(source)
      post(s"/api/pipelines/$pipeline/run").status shouldBe 200
      val kept = count("node_snapshots")
      kept should be > 0
      expireAccess(); fake.requests.clear()
      val off = buildRoutes(flags("twitchSource=none")).routes
      def viaOff(method: HttpMethod, uri: String) = send(request(method, uri), Some(off))
      Seq(
        viaOff(HttpMethods.GET, s"/api/sources/$source/preview"),
        viaOff(HttpMethods.POST, s"/api/sources/$source/refresh"),
        viaOff(HttpMethods.GET, s"/api/data-sources/$source/sample"),
        viaOff(HttpMethods.GET, s"/api/pipelines/$pipeline/steps/$step/preview"),
        viaOff(HttpMethods.POST, s"/api/pipelines/$pipeline/run?dry=true")
      ).foreach { answer =>
        withClue(answer.body) {
          answer.status shouldBe 422
          answer.body should include("Twitch is turned off for this account")
        }
      }
      viaOff(HttpMethods.POST, s"/api/pipelines/$pipeline/run").status should not be 200
      val edit = send(request(HttpMethods.PATCH, s"/api/data-sources/$source", body = Some("""{"config":{"dataset":"channel_totals"}}""")), Some(off))
      edit.status shouldBe 403
      edit.body should include("FEATURE_OFF")
      fake.seen shouldBe empty
      count("node_snapshots") shouldBe kept
      count("data_sources") shouldBe 1
      viaOff(HttpMethods.DELETE, "/api/twitch/oauth").status shouldBe 204
      count("twitch_grants") shouldBe 0
      count("connector_credentials") shouldBe 0
      fake.seenAt("/oauth2/revoke") should have size 1
    }
  }

  "disconnect and deletion" should {
    "leave no grant or credential and send a revoke" in {
      connect()
      send(request(HttpMethods.DELETE, "/api/twitch/oauth")).status shouldBe 204
      count("twitch_grants") shouldBe 0
      count("connector_credentials") shouldBe 0
      fake.seenAt("/oauth2/revoke") should have size 1
    }

    "answer 204 when Twitch cannot be reached for the revoke" in {
      connect()
      val dead = settings().copy(http = Some(new TwitchHttp("http://127.0.0.1:1", "http://127.0.0.1:1", onlyLoopback, (_, _) => false)))
      send(request(HttpMethods.DELETE, "/api/twitch/oauth"), Some(buildRoutes(twitch = dead).routes)).status shouldBe 204
      count("twitch_grants") shouldBe 0
    }

    "cascade from deleting a user with a grant and sources but no pipeline" in {
      val id = UUID.randomUUID().toString
      connect("s-b")
      createSource(session = "s-b")
      startFlow("s-b")
      sql(sqlu"DELETE FROM users WHERE id = $ownerB::uuid")
      Seq("twitch_grants", "twitch_grant_states", "connector_credentials", "data_sources").foreach(t => count(t) shouldBe 0)
      sql(sqlu"INSERT INTO users (id, email, created_at, tier) VALUES ($ownerB::uuid, ${id + "@hel2257.test"}, now(), 'owner')")
    }
  }
}
