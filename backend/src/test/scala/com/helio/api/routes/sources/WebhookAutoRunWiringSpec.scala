package com.helio.api.routes.sources

import com.helio.domain.model.PipelineId
import com.helio.domain.steps.ComputeConfig
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import scala.concurrent.ExecutionContext

/** HEL-604 task 4.6: the delivery route as `ApiRoutes` wires it arms the auto-run of the pipelines that read the source. */
class WebhookAutoRunWiringSpec extends WebhookIngestFixture {

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)
  override protected def autoRunDebounceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineAutoRunDebounceRepository =
    new PipelineAutoRunDebounceRepository(ctx)(ec)

  private def pipelineOver(sourceId: String): String = {
    val body  = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(sourceId)))).compactPrint
    val reply = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(body)))
    assert(reply.status == 201, s"pipeline create answered ${reply.status}: ${reply.body}")
    reply.json.fields("id").asInstanceOf[JsString].value
  }

  /** `(armed_by_delivery, seconds from now to fire_at)`. */
  private def debounce(pipelineId: String): Option[(Boolean, Long)] =
    await(privilegedDb.run(
      sql"""SELECT armed_by_delivery, extract(epoch FROM fire_at - now())::bigint FROM pipeline_auto_run_debounce
            WHERE pipeline_id = $pipelineId""".as[(Boolean, Long)].headOption
    ))

  private def armed(sourceId: String): Vector[Boolean] =
    await(privilegedDb.run(sql"SELECT run_armed FROM webhook_payloads WHERE data_source_id = $sourceId".as[Boolean]))

  private def eventually(check: => Boolean): Unit = {
    val deadline = Instant.now().plusSeconds(10)
    while (!check && Instant.now().isBefore(deadline)) Thread.sleep(20)
    check shouldBe true
  }

  "a delivery through the routes" should {
    "arm the pipeline that reads the source, and mark the delivery armed" in {
      val (id, token) = newHook()
      val pipeline    = pipelineOver(id)
      post(id, token, """[{"a":1}]""").status shouldBe 200
      eventually(armed(id) == Vector(true))
      debounce(pipeline).map(_._1) shouldBe Some(true)
      debounce(pipeline).map(_._2).get should be <= 5L
    }

    "schedule nothing when it is refused" in {
      val (id, token) = newHook()
      val pipeline    = pipelineOver(id)
      post(id, token, "1").status shouldBe 422
      post(id, "helio_whk_wrong", """[{"a":1}]""").status shouldBe 401
      Thread.sleep(500)
      debounce(pipeline) shouldBe None
    }

    "say nothing about a denied pipeline, which gets no run" in {
      val (id, token) = newHook()
      val denied      = pipelineOver(id)
      val allowed     = pipelineOver(id)
      await(new PipelineStepRepository(ctx)(system.dispatcher).insertInternal(
        PipelineId(denied), "compute", ComputeConfig("", "1 + 1", None), enabled = true, parentStepId = None, explicitRootId = None))
      val reply = post(id, token, """[{"a":1}]""")
      reply.status shouldBe 200
      reply.json.fields.keySet shouldBe Set("rowCount", "receivedAt")
      eventually(armed(id) == Vector(true))
      debounce(denied) shouldBe None
      debounce(allowed).map(_._1) shouldBe Some(true)
    }

    "report schema drift on the pipeline once a delivery changes the columns" in {
      val (id, token) = newHook()
      post(id, token, """[{"a":1}]""").status shouldBe 200
      val pipeline = pipelineOver(id)
      send(req(HttpMethods.POST, s"/api/pipelines/$pipeline/run", userA)).status shouldBe 200
      def drift: Option[JsValue] = {
        val reply = send(req(HttpMethods.GET, s"/api/pipelines/$pipeline/analyze", userA))
        assert(reply.status == 200, s"analyze answered ${reply.status}: ${reply.body}")
        reply.json.fields.get("sourceSchemaDrift")
      }
      drift shouldBe None
      post(id, token, """[{"b":"x"}]""").status shouldBe 200
      val changed = drift.getOrElse(fail("no drift")).asJsObject
      changed.fields("addedColumns").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name")) shouldBe Vector(JsString("b"))
      changed.fields("removedColumns").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name")) shouldBe Vector(JsString("a"))
    }
  }
}
