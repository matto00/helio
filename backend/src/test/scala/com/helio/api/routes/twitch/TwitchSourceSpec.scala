package com.helio.api.routes.twitch

import com.helio.testsupport.twitch.{FakeReply, FakeTwitch, TwitchFixture}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2257 tasks 5.6 and 5.7: the datasets, their constant schemas, and bounded rate-limit and failure handling. */
class TwitchSourceSpec extends AnyWordSpec with Matchers with TwitchFixture {

  /** The stored column list: names and wire types (a source's stored schema carries no nullability for any kind). */
  private def schema(sourceId: String): Vector[(String, String)] =
    sql(sql"SELECT inferred_schema::text FROM data_sources WHERE id = $sourceId".as[String].head).parseJson
      .asInstanceOf[JsArray].elements.map(_.asJsObject).map { f =>
        (f.fields("name").asInstanceOf[JsString].value, f.fields("type").asInstanceOf[JsString].value)
      }.sortBy(_._1)

  private val currentStream = Vector(
    ("category", "string"), ("channel", "string"), ("live", "boolean"), ("started_at", "timestamp"), ("title", "string"),
    ("viewer_count", "integer")
  )

  private def runRows(sourceId: String): Vector[JsObject] = {
    val pipeline = post("/api/pipelines", Some(JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId)))).compactPrint))
    withClue(pipeline.body)(pipeline.status shouldBe 201)
    val id = pipeline.json.fields("id").asInstanceOf[JsString].value
    rows(post(s"/api/pipelines/$id/run"))
  }

  "current_stream" should {
    "return the live row with the fixed columns" in {
      connect()
      val id   = createSource("current_stream")
      val row  = rows(preview(id)).head
      row.fields("channel") shouldBe JsString("streamer_one")
      row.fields("live") shouldBe JsTrue
      row.fields("viewer_count") shouldBe JsNumber(42)
      row.fields("title") shouldBe JsString("Speedrun night")
      row.fields("category") shouldBe JsString("Celeste")
      row.fields("started_at") shouldBe JsString("2026-12-25T18:00:00Z")
      schema(id) shouldBe currentStream
      runRows(id).head.fields.keySet shouldBe currentStream.map(_._1).toSet
    }

    "return one offline row with the same schema" in {
      connect()
      fake.streamData = Vector.empty
      val id  = createSource("current_stream")
      val all = rows(preview(id))
      all should have size 1
      all.head.fields("live") shouldBe JsFalse
      all.head.fields("viewer_count") shouldBe JsNumber(0)
      Seq("title", "category", "started_at").foreach(k => all.head.fields.getOrElse(k, JsNull) shouldBe JsNull)
      schema(id) shouldBe currentStream
      runRows(id) should have size 1
    }

    "ignore a client's channel and keep the recorded login after a rename" in {
      connect()
      val body   = JsObject("name" -> JsString("x"), "type" -> JsString("twitch"), "config" -> JsObject(
        "dataset" -> JsString("current_stream"), "broadcasterId" -> JsString("555"), "channel" -> JsString("someone_else")))
      val answer = post("/api/sources", Some(body.compactPrint))
      answer.status shouldBe 201
      val config = answer.json.fields("source").asJsObject.fields("config").asJsObject
      config.fields("broadcasterId") shouldBe JsString("1001")
      config.fields("channel") shouldBe JsString("streamer_one")
    }
  }

  "channel_totals" should {
    "return the follower count, zero included" in {
      connect()
      fake.followerTotal = 0; fake.followers = Vector.empty
      val id = createSource("channel_totals")
      rows(preview(id)) shouldBe Vector(JsObject("channel" -> JsString("streamer_one"), "follower_count" -> JsNumber(0)))
      schema(id) shouldBe Vector(("channel", "string"), ("follower_count", "integer"))
    }

    "fail with a curated message when the total is missing" in {
      connect()
      val id = createSource("channel_totals")
      fake.apiAlways = Some(FakeReply(200, """{"data":[]}"""))
      val answer = preview(id)
      answer.status shouldBe 503
      answer.body should include("Twitch sent an answer Helio could not read")
    }
  }

  "recent_followers" should {
    "return names and times only, newest first, at most 100" in {
      connect()
      fake.followers = (1 to 120).toVector.map(FakeTwitch.follower)
      val id  = createSource("recent_followers")
      val all = rows(preview(id))
      all should have size 100
      all.head shouldBe JsObject("follower_name" -> JsString("Follower 1"), "followed_at" -> JsString("2026-12-20T10:00:00Z"))
      fake.apiCalls.last.params("first") shouldBe "100"
      schema(id) shouldBe Vector(("followed_at", "timestamp"), ("follower_name", "string"))
      val run = runRows(id)
      run.head.fields.keySet shouldBe Set("follower_name", "followed_at")
      sql(sql"SELECT config::text || inferred_schema::text FROM data_sources WHERE id = $id".as[String].head) should not include "login_of_"
      sql(sql"SELECT count(*) FROM node_snapshots WHERE row_to_json(node_snapshots)::text LIKE '%login_of_%' OR row_to_json(node_snapshots)::text LIKE '%90001%'".as[Int].head) shouldBe 0
    }

    "return zero rows with the schema for no followers" in {
      connect()
      fake.followerTotal = 0; fake.followers = Vector.empty
      val id = createSource("recent_followers")
      rows(preview(id)) shouldBe empty
      schema(id) should have size 2
    }
  }

  "a source without a grant" should {
    "be refused with 400 and store nothing" in {
      val answer = post("/api/sources", Some(createBody("current_stream")))
      answer.status shouldBe 400
      answer.body should include("Twitch is not connected")
      count("data_sources") shouldBe 0
    }

    "refuse infer, test, a config edit and an unknown dataset" in {
      connect()
      val probe = JsObject("type" -> JsString("twitch"), "config" -> JsObject("dataset" -> JsString("current_stream"))).compactPrint
      post("/api/sources/infer", Some(probe)).status shouldBe 400
      post("/api/sources/test", Some(probe)).status shouldBe 400
      post("/api/sources", Some(createBody("chat"))).status shouldBe 400
      val id = createSource()
      send(request(HttpMethods.PATCH, s"/api/data-sources/$id", body = Some("""{"config":{"dataset":"channel_totals"}}"""))).status shouldBe 400
    }
  }

  "rate limits and failures" should {
    def failing(reply: FakeReply): (Int, String, Int) = {
      connect()
      val id = createSource()
      fake.requests.clear()
      fake.apiAlways = Some(reply)
      val answer = preview(id)
      (answer.status, answer.body, fake.apiCalls.size)
    }

    "retry a short 429 and return rows" in {
      connect()
      val id = createSource()
      fake.script(FakeReply(429, "{}", Map("Ratelimit-Reset" -> (System.currentTimeMillis() / 1000 + 1).toString)))
      rows(preview(id)) should have size 1
    }

    "report a long 429 at once, naming the wait" in {
      val (status, body, calls) = failing(FakeReply(429, "{}", Map("Ratelimit-Reset" -> (System.currentTimeMillis() / 1000 + 40).toString)))
      status shouldBe 422
      body should include regex "Twitch is limiting how often Helio can read. Try again in about (3[89]|40|41) seconds"
      calls shouldBe 1
    }

    "give up after two retries of a 429 with no reset" in {
      val (status, _, calls) = failing(FakeReply(429, "{}"))
      status shouldBe 422
      calls shouldBe 3
    }

    "retry a 503 once" in {
      val (status, body, calls) = failing(FakeReply(503, """{"message":"SECRET-UPSTREAM-TEXT"}"""))
      status shouldBe 503
      body should include("Twitch is unavailable right now")
      body should not include "SECRET-UPSTREAM-TEXT"
      calls shouldBe 2
    }

    "not retry a 500, and never follow a redirect" in {
      val (status, _, calls) = failing(FakeReply(500, "{}"))
      status shouldBe 503
      calls shouldBe 1
      fake.requests.clear()
      fake.apiAlways = Some(FakeReply(302, "", Map("Location" -> s"${fake.base}/helix/elsewhere")))
      val id = sql(sql"SELECT id FROM data_sources".as[String].head)
      preview(id).status shouldBe 503
      fake.seenAt("/helix/elsewhere") shouldBe empty
    }

    "refuse an oversize body" in {
      val (status, _, _) = failing(FakeReply(200, "{\"data\":[],\"pad\":\"" + ("x" * (300 * 1024)) + "\"}"))
      status shouldBe 503
    }

    "end a silent server's read within 15 seconds" in {
      connect()
      val id = createSource()
      fake.apiAlways = Some(FakeReply(200, "{}", delayMillis = 25000))
      val started = System.nanoTime()
      val answer  = preview(id)
      answer.status shouldBe 503
      (System.nanoTime() - started) / 1000000000L should be <= 17L
    }

    "refresh once after a 401 and fail as unavailable on a second" in {
      connect()
      val id = createSource()
      fake.killAccessTokens()
      rows(preview(id)) should have size 1
      fake.refreshCalls should have size 1
      fake.apiAlways = Some(FakeReply(401, "{}"))
      val answer = preview(id)
      answer.status shouldBe 503
      reconnectNeeded() shouldBe false
    }
  }
}
