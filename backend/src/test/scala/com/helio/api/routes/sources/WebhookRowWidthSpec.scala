package com.helio.api.routes.sources

import com.helio.domain.engine.RunLimits
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-604: a delivery holding a row too wide for a run is refused at the door, so a `200` never replaces rows that run with rows that
 *  never can. Every case goes over HTTP, through a pipeline with a table Output (the run writes its snapshot and history). */
class WebhookRowWidthSpec extends WebhookIngestFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)
  override protected def pipelineRunGuardConfig: PipelineRunGuardConfig =
    PipelineRunGuardConfig.fromEnv().copy(sourceFetchRateLimitPerWindow = 100000)

  private val Limit = RunLimits.MaxRowRenderChars.toInt

  /** `{"s":"..."}` adds eight characters to the text, so this row is exactly `width` characters as JSON. */
  private def stringRow(width: Int): String = s"""[{"s":"${"a" * (width - 8)}"}]"""

  private def tablePipeline(sourceId: String): String = {
    val body  = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId)))).compactPrint
    val reply = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(body)))
    assert(reply.status == 201, s"pipeline create answered ${reply.status}: ${reply.body}")
    val pipeline = reply.json.fields("id").asInstanceOf[JsString].value
    val output   = send(req(HttpMethods.POST, s"/api/pipelines/$pipeline/outputs", userA, Some("""{"kind":"table","name":"t"}""")))
    assert(output.status == 201, s"output create answered ${output.status}: ${output.body}")
    pipeline
  }

  private def run(pipelineId: String): Vector[JsValue] = {
    val reply = send(req(HttpMethods.POST, s"/api/pipelines/$pipelineId/run", userA))
    withClue(reply.body.take(300))(reply.status shouldBe 200)
    reply.json.fields("rows").asInstanceOf[JsArray].elements
  }

  private def refusedAndStillRunning(body: String): Unit = {
    val (id, token) = newHook()
    post(id, token, """[{"keep":1}]""").status shouldBe 200
    val pipeline = tablePipeline(id)
    run(pipeline) should have size 1
    val before = (storedPayloads(id), storedSchema(id))

    val reply = post(id, token, body)
    withClue(reply.body.take(300))(reply.status shouldBe 422)
    reply.body should include(Limit.toString)
    reply.body should include("parent's name")

    (storedPayloads(id), storedSchema(id)) shouldBe before
    previewRows(id) should have size 1
    run(pipeline) should have size 1
    ()
  }

  "a delivery with a row too wide for a run" should {
    "be refused when 10 KB of nested names flatten past the limit, and keep the rows" in {
      val parent = "p" * 2400
      val fields = (0 until 900).map(i => s""""f$i":1""").mkString(",")
      val body   = s"""[{"$parent":{$fields}}]"""
      body.length should be < 16 * 1024
      refusedAndStillRunning(body)
    }

    "be refused when it is one string of nearly 2 MiB, and keep the rows" in {
      refusedAndStillRunning(stringRow(2 * 1024 * 1024 - 2))
    }

    "be refused when only one row among good ones is one character too wide" in {
      refusedAndStillRunning("""[{"s":"ok"},""" + stringRow(Limit + 1).drop(1))
    }
  }

  "a delivery with a row exactly at the limit" should {
    "be stored, previewed, run and written to the table Output" in {
      val (id, token) = newHook()
      val pipeline    = tablePipeline(id)
      val reply       = post(id, token, stringRow(Limit))
      withClue(reply.body.take(300))(reply.status shouldBe 200)
      previewRows(id) should have size 1
      run(pipeline) should have size 1
      await(privilegedDb.run(sql"SELECT length(data->>'s') FROM node_snapshots WHERE pipeline_id = $pipeline".as[Int])) shouldBe Vector(Limit - 8)
    }
  }
}
