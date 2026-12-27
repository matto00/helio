package com.helio.api.routes.twitch

import com.helio.testsupport.twitch.{FakeReply, TwitchFixture}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2257: follower names and stream titles are other people's free text, and Twitch's numbers are not to be trusted either. Every value
 *  ends in a readable row, through a real run, its saved rows and reading them back, or in a Twitch message in the run's stored error. */
class TwitchHostileTextSpec extends AnyWordSpec with Matchers with TwitchFixture {

  private val Bad = "\uFFFD"

  // One user drives every case, so each test gets its own route tree and with it its own request budget.
  override def beforeEach(): Unit = {
    super.beforeEach()
    routes = buildRoutes().routes
  }

  /** `name` is JSON string CONTENT, written into the reply as it is, so escapes and raw characters arrive exactly so. */
  private def followers(name: String, total: String = "1", followedAt: String = "2026-12-20T10:00:00Z"): FakeReply =
    FakeReply(200, s"""{"total":$total,"data":[{"user_id":"1","user_login":"l","user_name":"$name","followed_at":"$followedAt"}]}""")

  private def stream(title: String, viewers: String = "7", startedAt: String = "2026-12-25T18:00:00Z"): FakeReply =
    FakeReply(200, s"""{"data":[{"title":"$title","game_name":"$title","viewer_count":$viewers,"started_at":"$startedAt"}]}""")

  private def pipelineOver(sourceId: String): (String, String) = {
    val body = JsObject(
      "name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId))),
      "steps" -> JsArray(JsObject("clientId" -> JsString("s1"), "type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(5)))),
      "outputs" -> JsArray(JsObject("nodeStepClientId" -> JsString("s1"), "kind" -> JsString("table"), "name" -> JsString("o"),
        "config" -> JsObject("historyPayloads" -> JsTrue)))
    )
    val answer = post("/api/pipelines", Some(body.compactPrint))
    withClue(answer.body)(answer.status shouldBe 201)
    val id     = answer.json.fields("id").asInstanceOf[JsString].value
    val output = sql(sql"SELECT id::text FROM outputs WHERE pipeline_id = $id".as[String].head)
    (id, output)
  }

  private def connected(dataset: String): (String, String, String) = {
    connect()
    val source             = createSource(dataset)
    val (pipeline, output) = pipelineOver(source)
    (source, pipeline, output)
  }

  /** The reply ends in rows holding `expected` under `column`, everywhere rows are read, twice over. */
  private def readable(dataset: String, reply: FakeReply, column: String, expected: String): Unit = {
    val (source, pipeline, output) = connected(dataset)
    fake.apiAlways = Some(reply)
    def value(row: JsValue) = row.asJsObject.fields(column)
    value(rows(preview(source)).head) shouldBe JsString(expected)
    for (_ <- 1 to 2) {
      val run = post(s"/api/pipelines/$pipeline/run")
      withClue(run.body.take(300))(run.status shouldBe 200)
      value(rows(run).head) shouldBe JsString(expected)
    }
    val saved = get(s"/api/outputs/$output/rows")
    withClue(saved.body.take(300))(saved.status shouldBe 200)
    value(saved.json.fields("items").asInstanceOf[JsArray].elements.head) shouldBe JsString(expected)
    val history = get(s"/api/outputs/$output/history")
    withClue(history.body.take(300))(history.status shouldBe 200)
    val point = sql(sql"SELECT id::text FROM output_snapshot_history ORDER BY captured_at DESC LIMIT 1".as[String].head)
    val kept  = get(s"/api/outputs/$output/history/$point/rows")
    withClue(kept.body.take(300))(kept.status shouldBe 200)
    value(rows(kept).head) shouldBe JsString(expected)
    val step = sql(sql"SELECT id FROM pipeline_steps WHERE pipeline_id = $pipeline".as[String].head)
    get(s"/api/pipelines/$pipeline/steps/$step/preview").status shouldBe 200
    get(s"/api/data-sources/$source/sample").status shouldBe 200
    ()
  }

  /** The reply ends in the unreadable message: on the preview, and as the failed run's stored error. */
  private def refused(dataset: String, reply: FakeReply): Unit = {
    val (source, pipeline, _) = connected(dataset)
    fake.apiAlways = Some(reply)
    val message = "Twitch sent an answer Helio could not read; try again shortly"
    val direct  = preview(source)
    withClue(direct.body.take(300))(direct.body should include(message))
    post(s"/api/pipelines/$pipeline/run").status should not be 200
    val logs = sql(sql"SELECT error_log FROM pipeline_runs WHERE pipeline_id = $pipeline AND status = 'failed'".as[String])
    logs should not be empty
    all(logs) should include(message)
    ()
  }

  private val strings = Vector(
    "an escaped U+0000"       -> ("a\\u0000b" -> s"a${Bad}b"),
    "an escaped U+FFFF"       -> ("a\\uffffb" -> s"a${Bad}b"),
    "a raw U+FFFF"            -> ("a\uffffb" -> s"a${Bad}b"),
    "a lone high surrogate"   -> ("a\\ud800b" -> s"a${Bad}b"),
    "a lone low surrogate"    -> ("a\\udc00" -> s"a$Bad"),
    "a surrogate pair (kept)" -> ("a\\ud83c\\udfae" -> "a\ud83c\udfae")
  )

  strings.foreach { case (label, (wire, expected)) =>
    s"a follower name holding $label" should {
      "end in a readable row" in readable("recent_followers", followers(wire), "follower_name", expected)
    }
    s"a stream title holding $label" should {
      "end in a readable row" in readable("current_stream", stream(wire), "title", expected)
    }
  }

  "a very long stream title" should {
    "end in a readable row" in {
      // Title and category both carry it: just under the 256 KB reply cap.
      val title = "t" * 120000
      readable("current_stream", stream(title), "title", title)
    }
  }

  private val numbers = Vector("hundreds of digits" -> ("9" * 400), "a huge exponent" -> "1e50", "a negative" -> "-1", "a fraction" -> "1.5")

  numbers.foreach { case (label, number) =>
    s"a viewer_count of $label" should {
      "end in the unreadable message" in refused("current_stream", stream("t", viewers = number))
    }
    s"a follower total of $label" should {
      "end in the unreadable message" in refused("channel_totals", followers("x", total = number))
    }
  }

  "a time that is not one" should {
    "end in the unreadable message for a stream start" in refused("current_stream", stream("t", startedAt = "yesterday\\u0000"))
    "end in the unreadable message for a follow time" in refused("recent_followers", followers("x", followedAt = "not-a-time"))
  }
}
