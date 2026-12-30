package com.helio.api

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{JsonSchemaValidation, TwoUserRlsApiFixture}
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.apache.pekko.stream.scaladsl.{Framing, Sink}
import org.apache.pekko.util.ByteString
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-2276: `POST /api/run-events` (what it starts with, what it hides, what it refuses) and `POST /api/run-reads` (the same
 *  answer as each single request, one count of the general limit), over the whole route tree on a real RLS database.
 *  Access while the stream is open, and the limits of the joint read, are in the route-level specs beside this one. */
class SharedRunApiSpec extends TwoUserRlsApiFixture {

  private val GeneralLimit = 400

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(GeneralLimit, 60)
  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository =
    new PipelineRunRepository(ctx)(ec)

  private implicit lazy val ec: ExecutionContext = system.toTyped.executionContext
  private implicit lazy val mat: Materializer    = SystemMaterializer(system.toTyped).materializer
  private lazy val handler: HttpRequest => Future[HttpResponse] = Route.toFunction(routes)(system.toTyped)

  private def call(method: HttpMethod, path: String, user: String, body: Option[String] = None): (Int, String) = {
    val res = await(handler(req(method, path, user, body)))
    res.status.intValue -> await(res.entity.toStrict(10.seconds)).data.utf8String
  }

  private def created(path: String, user: String, body: String): JsObject = {
    val (status, text) = call(HttpMethods.POST, path, user, Some(body))
    withClue(s"POST $path $text: ") { status should (be >= 200 and be < 300) }
    text.parseJson.asJsObject
  }
  private def idOf(o: JsObject): String = o.fields("id").convertTo[String]

  private final case class Seeded(pipeline: String, table: String, metric: String)

  /** A dataset-backed pipeline with a table and a metric Output, run once through the real engine. */
  private def seedPipeline(user: String, run: Boolean = true): Seeded = {
    val source = idOf(created("/api/data-sources", user,
      """{"name":"s","type":"static","columns":[{"name":"name","type":"string"},{"name":"score","type":"integer"}],"rows":[["a",1],["b",2],["c",3]]}"""))
    val pipeline = idOf(created("/api/pipelines", user, s"""{"name":"p","roots":[{"sourceId":"$source"}]}"""))
    val table    = idOf(created(s"/api/pipelines/$pipeline/outputs", user, """{"kind":"table","name":"t","config":{}}"""))
    val metric = idOf(created(s"/api/pipelines/$pipeline/outputs", user,
      """{"kind":"metric","name":"m","config":{"fieldMapping":{"value":"score"},"aggregation":{"agg":"sum"}}}"""))
    if (run) created(s"/api/pipelines/$pipeline/run", user, "{}")
    Seeded(pipeline, table, metric)
  }

  /** A finished (or unfinished: `endedAgo = None`) run written directly, so its times are exactly what the case needs. */
  private def insertRun(pipeline: String, status: String, startedAgo: Int, endedAgo: Option[Int]): String = {
    val id = UUID.randomUUID().toString
    val ended = endedAgo.fold("NULL")(s => s"now() - interval '$s seconds'")
    await(superDb.run(sqlu"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at)
                             VALUES ($id, $pipeline, $status, now() - make_interval(secs => $startedAgo), #$ended)"""))
    id
  }

  /** The first `n` frames of a stream, then the connection is dropped. */
  private def frames(user: String, ids: Seq[String], n: Int = 2): (HttpResponse, Seq[String]) = {
    val body = JsObject("pipelineIds" -> JsArray(ids.map(JsString(_)).toVector)).compactPrint
    val res  = await(handler(req(HttpMethods.POST, "/api/run-events", user, Some(body))))
    res.status shouldBe StatusCodes.OK
    val read = res.entity.dataBytes
      .via(Framing.delimiter(ByteString("\n\n"), 1 << 20))
      .map(_.utf8String)
      .take(n.toLong)
      .runWith(Sink.seq)
    res -> await(read)
  }

  /** pipelineId -> (runId, status, ageMs) of the `latest-runs` frame. */
  private def latestRuns(user: String, ids: Seq[String]): Map[String, Seq[(String, String, Long)]] = {
    val frame = frames(user, ids)._2(1)
    frame should startWith("event: latest-runs\ndata: ")
    val data = frame.stripPrefix("event: latest-runs\ndata: ").parseJson
    validAgainst("run-events-frame", data) shouldBe true
    data.asJsObject.fields("pipelines").convertTo[Vector[JsValue]].map { p =>
      val o = p.asJsObject
      o.fields("pipelineId").convertTo[String] -> o.fields("runs").convertTo[Vector[JsValue]].map { r =>
        val f = r.asJsObject.fields
        (f("runId").convertTo[String], f("status").convertTo[String], f("ageMs").convertTo[Long])
      }
    }.toMap
  }

  private def validAgainst(name: String, value: JsValue): Boolean =
    JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile(s"pipelines/$name.schema.json"), value.compactPrint).isEmpty

  private def reads(user: String, items: Seq[JsObject]): (Int, Map[Int, (Int, String)], String) = {
    val body           = JsObject("reads" -> JsArray(items.toVector)).compactPrint
    val (status, text) = call(HttpMethods.POST, "/api/run-reads", user, Some(body))
    val lines = if (status != 200) Map.empty[Int, (Int, String)] else
      text.split("\n").toSeq.filter(_.nonEmpty).map { line =>
        val json = line.parseJson
        validAgainst("run-reads-line", json) shouldBe true
        val f    = json.asJsObject.fields
        // the body exactly as it was written, not re-printed
        f("index").convertTo[Int] -> (f("status").convertTo[Int] -> line.substring(line.indexOf("\"body\":") + 7, line.length - 1))
      }.toMap
    (status, lines, text)
  }

  private def rows(output: String, extra: (String, JsValue)*): JsObject =
    JsObject((Seq[(String, JsValue)]("kind" -> JsString("rows"), "outputId" -> JsString(output), "offset" -> JsNumber(0), "limit" -> JsNumber(200)) ++ extra).toMap)
  private def read(kind: String, id: String): JsObject =
    JsObject("kind" -> JsString(kind), (if (kind == "pipeline") "pipelineId" else "outputId") -> JsString(id))

  "POST /api/run-events" should {

    "start with the newest succeeded and newest finished run of each pipeline, by completion" in {
      val missed, queued, failedAfter, dryAfter, overlapping = seedPipeline(userA, run = false)
      val none                                               = seedPipeline(userA, run = false)
      val m = insertRun(missed.pipeline, "succeeded", 30, Some(20))
      val q = insertRun(queued.pipeline, "succeeded", 60, Some(50)); insertRun(queued.pipeline, "queued", 5, None)
      val s1 = insertRun(failedAfter.pipeline, "succeeded", 40, Some(30)); val f1 = insertRun(failedAfter.pipeline, "failed", 20, Some(10))
      val s2 = insertRun(dryAfter.pipeline, "succeeded", 40, Some(30)); val d2 = insertRun(dryAfter.pipeline, "dry_run", 20, Some(10))
      insertRun(overlapping.pipeline, "succeeded", 30, Some(25))
      val later = insertRun(overlapping.pipeline, "succeeded", 40, Some(5)) // started first, ended last

      val latest = latestRuns(userA, Seq(missed, queued, failedAfter, dryAfter, overlapping, none).map(_.pipeline))

      latest(missed.pipeline).map(_._1) shouldBe Seq(m)
      latest(missed.pipeline).head._3 should (be >= 19000L and be < 60000L)
      latest(queued.pipeline).map(_._1) shouldBe Seq(q)
      latest(failedAfter.pipeline).map(r => r._1 -> r._2).toSet shouldBe Set(s1 -> "succeeded", f1 -> "failed")
      latest(dryAfter.pipeline).map(r => r._1 -> r._2).toSet shouldBe Set(s2 -> "succeeded", d2 -> "dry_run")
      latest(overlapping.pipeline).map(_._1) shouldBe Seq(later)
      latest(none.pipeline) shouldBe empty
    }

    "leave out an unknown pipeline and another user's alike, and answer 200" in {
      val mine    = seedPipeline(userA)
      val theirs  = seedPipeline(userB)
      val unknown = UUID.randomUUID().toString
      latestRuns(userA, Seq(mine.pipeline, theirs.pipeline, unknown)).keySet shouldBe Set(mine.pipeline)
      frames(userA, Seq(theirs.pipeline))._2 shouldBe frames(userA, Seq(unknown))._2
    }

    "refuse a malformed body with 400, an oversized one with 413 and a missing CSRF header with 403" in {
      val tooMany = (1 to 101).map(i => s"\"p$i\"").mkString(",")
      for (bad <- Seq("""{"pipelineIds":[]}""", s"""{"pipelineIds":[$tooMany]}""", """{"pipelineIds":["a","a"]}""",
             """{"pipelineIds":["a/b"]}""", """{"pipelineIds":"a"}""", """{"pipelineIds":["a"],"x":1}""", "not json")) {
        withClue(s"${bad.take(40)}: ") { call(HttpMethods.POST, "/api/run-events", userA, Some(bad))._1 shouldBe 400 }
      }
      val huge = s"""{"pipelineIds":["a"]}""" + " " * (17 * 1024)
      call(HttpMethods.POST, "/api/run-events", userA, Some(huge))._1 shouldBe 413
      val noCsrf = req(HttpMethods.POST, "/api/run-events", userA, Some("""{"pipelineIds":["a"]}""")).removeHeader("X-Helio-Requested-With")
      await(handler(noCsrf)).status shouldBe StatusCodes.Forbidden
    }
  }

  "POST /api/run-reads" should {

    "answer every kind of read byte for byte as its single request does, errors included" in {
      val mine    = seedPipeline(userA)
      val theirs  = seedPipeline(userB)
      val unknown = UUID.randomUUID().toString
      val insight = idOf(created(s"/api/pipelines/${mine.pipeline}/outputs", userA, """{"kind":"insight","name":"i","config":{}}"""))
      val filter  = """{"ops":[{"column":"name","op":"eq","value":"b"}]}"""
      val badFilter = """{"ops":[{"column":"nope","op":"eq","value":"b"}]}"""
      def enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

      val cases: Seq[(JsObject, String)] = Seq(
        rows(mine.table)                             -> s"/api/outputs/${mine.table}/rows?offset=0&limit=200",
        rows(mine.table, "sort" -> JsString("score:desc"), "filter" -> JsString(filter)) ->
          s"/api/outputs/${mine.table}/rows?offset=0&limit=200&sort=score%3Adesc&filter=${enc(filter)}",
        rows(mine.metric, "filter" -> JsString(filter)) -> s"/api/outputs/${mine.metric}/rows?offset=0&limit=200&filter=${enc(filter)}",
        rows(mine.table, "filter" -> JsString(badFilter)) -> s"/api/outputs/${mine.table}/rows?offset=0&limit=200&filter=${enc(badFilter)}",
        rows(mine.table, "sort" -> JsString("score:sideways")) -> s"/api/outputs/${mine.table}/rows?offset=0&limit=200&sort=score%3Asideways",
        rows(theirs.table)                           -> s"/api/outputs/${theirs.table}/rows?offset=0&limit=200",
        rows(unknown)                                -> s"/api/outputs/$unknown/rows?offset=0&limit=200",
        read("output", mine.table)                   -> s"/api/outputs/${mine.table}",
        read("output", theirs.table)                 -> s"/api/outputs/${theirs.table}",
        read("history", mine.metric)                 -> s"/api/outputs/${mine.metric}/history",
        read("history", unknown)                     -> s"/api/outputs/$unknown/history",
        read("insight", insight)                     -> s"/api/outputs/$insight/insight",
        read("insight", mine.table)                  -> s"/api/outputs/${mine.table}/insight",
        read("pipeline", mine.pipeline)              -> s"/api/pipelines/${mine.pipeline}",
        read("pipeline", theirs.pipeline)            -> s"/api/pipelines/${theirs.pipeline}",
        read("pipeline", unknown)                    -> s"/api/pipelines/$unknown"
      )

      val (status, lines, _) = reads(userA, cases.map(_._1))
      status shouldBe 200
      lines.keySet shouldBe cases.indices.toSet
      cases.zipWithIndex.foreach { case ((item, path), i) =>
        val single = call(HttpMethods.GET, path, userA)
        withClue(s"${item.compactPrint}: ") { lines(i) shouldBe single }
      }
      lines.values.map(_._1).toSet shouldBe Set(200, 400, 404)
      lines(cases.indexWhere(_._2 == s"/api/outputs/$insight/insight"))._1 shouldBe 200
    }

    "refuse a malformed read with a 400 for the whole request" in {
      val ok = rows("abc")
      for (bad <- Seq(
             JsObject("kind" -> JsString("rows"), "outputId" -> JsString("abc")),
             rows("abc", "limit" -> JsNumber(201)),
             rows("a/b"),
             rows("abc", "path" -> JsString("/api/auth/me")),
             rows("abc", "sort" -> JsNumber(1)),
             read("delete", "abc"),
             JsObject("kind" -> JsString("output")))) {
        withClue(s"${bad.compactPrint}: ") { reads(userA, Seq(ok, bad))._1 shouldBe 400 }
      }
      reads(userA, Nil)._1 shouldBe 400
      reads(userA, Seq.fill(101)(ok))._1 shouldBe 400
      call(HttpMethods.POST, "/api/run-reads", userA, Some("{\"reads\":[" + " " * (257 * 1024) + "]}"))._1 shouldBe 413
    }

    "decide access for every request anew: an Output taken away between two requests is not found in the second" in {
      val shared = seedPipeline(userA)
      await(superDb.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                               VALUES ('pipeline', ${shared.pipeline}, $userB::uuid, 'viewer', now())"""))
      val items = Seq(read("output", shared.table), rows(shared.table))
      reads(userB, items)._2.values.map(_._1).toSet shouldBe Set(200)

      await(superDb.run(sqlu"DELETE FROM resource_permissions WHERE resource_id = ${shared.pipeline}"))

      val after = reads(userB, items)._2
      after.values.map(_._1).toSet shouldBe Set(404)
      after(0) shouldBe call(HttpMethods.GET, s"/api/outputs/${shared.table}", userB)
    }

    "count once against the general limit however many reads it holds" in {
      reads(userC, Seq.fill(100)(read("output", "nothing-here")))._1 shouldBe 200
      val after = (1 until GeneralLimit).map(_ => call(HttpMethods.GET, "/api/outputs/nothing-here", userC)._1)
      after.toSet shouldBe Set(404)
      call(HttpMethods.GET, "/api/outputs/nothing-here", userC)._1 shouldBe 429
      reads(userC, Seq(read("output", "nothing-here")))._1 shouldBe 429
    }
  }
}
