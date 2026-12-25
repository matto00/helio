package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.sources.{WebhookIngestSettings, WebhookShapes}
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-604: the delivery with the largest reservation per byte fits pools of the production sizes on its own, so it is stored rather than
 *  answered busy for ever. The pools are its own, so nothing else in the JVM holds any of them. */
class WebhookDensestDeliverySpec extends WebhookIngestFixture {

  private val body  = new WeightedReadPool(SourceReadLimits.DefaultReadBodyPoolBytes)
  private val parse = new WeightedReadPool(SourceReadLimits.DefaultReadPoolBytes)

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = new PipelineRunRepository(ctx)(ec)
  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    readPools = new DefaultReadPools(body, parse, new PrincipalSlots(), budgetBytes = SourceReadLimits.DefaultReadBudgetBytes)
  ))

  "the densest 2 MiB delivery" should {
    "be stored through pools of the production sizes, release all it held, and run" in {
      val (id, token) = newHook()
      val reply       = post(id, token, WebhookShapes.densestRows.utf8String)
      withClue(reply.body)(reply.status shouldBe 200)
      body.inUse shouldBe 0L
      parse.inUse shouldBe 0L
      // The run claims its rows from the production rows pool: a claim larger than the whole pool would be answered busy for ever.
      val pipeline = JsObject("name" -> JsString("p"), "roots" -> JsArray(JsObject("sourceId" -> JsString(id)))).compactPrint
      val created  = send(req(HttpMethods.POST, "/api/pipelines", userA, Some(pipeline)))
      withClue(created.body)(created.status shouldBe 201)
      val run = send(req(HttpMethods.POST, s"/api/pipelines/${created.json.fields("id").asInstanceOf[JsString].value}/run", userA))
      withClue(run.body.take(300))(run.status shouldBe 200)
      run.json.fields("rows").asInstanceOf[JsArray].elements should have size 2
    }

    "be refused for good, not answered busy, when it is one row" in {
      val (id, token) = newHook()
      val reply       = post(id, token, WebhookShapes.densest.utf8String)
      withClue(reply.body)(reply.status shouldBe 422)
      body.inUse shouldBe 0L
      parse.inUse shouldBe 0L
    }
  }
}
