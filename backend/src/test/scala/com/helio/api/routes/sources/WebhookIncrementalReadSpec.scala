package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRunRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.sources.{WebhookIngestSettings, WebhookShapes}
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import scala.concurrent.ExecutionContext

/** HEL-606 tasks 1.11, 3.5 and 3.7: what preview shows, that a source at its cap can always be read on pools of the production size, and that
 *  a pipeline over it still updates by itself. */
class WebhookIncrementalReadSpec extends WebhookIncrementalFixture {

  override protected def autoRunDebounceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineAutoRunDebounceRepository =
    new PipelineAutoRunDebounceRepository(ctx)(ec)

  // The preview's rows pool is the production size and its own, so nothing else in the JVM holds any of it.
  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    deliveriesPerMinute = 1000,
    readPools = new DefaultReadPools(new WeightedReadPool(SourceReadLimits.DefaultReadBodyPoolBytes),
      new WeightedReadPool(SourceReadLimits.DefaultReadPoolBytes), new PrincipalSlots(), budgetBytes = SourceReadLimits.DefaultReadBudgetBytes),
    previewRowsPool = new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes)
  ))

  private def readable(id: String, rows: Int): Unit = {
    previewRows(id) should not be empty
    rowCountOf(runResult(pipelineOver(id))) shouldBe rows
  }

  "a preview of a source in incremental mode" should {
    "show the 10 newest rows in arrival order, the newest last" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 50))
      accept(id, token, numbered(51, 1))
      previewRows(id).map(_.asJsObject.fields("n")) shouldBe (42 to 51).map(JsNumber(_)).toVector
    }

    "keep the first 10 in replace mode" in {
      val (id, token) = newHook()
      accept(id, token, numbered(1, 50))
      previewRows(id).map(_.asJsObject.fields("n")) shouldBe (1 to 10).map(JsNumber(_)).toVector
    }
  }

  "a source at its cap" should {
    "be readable when its rows are the densest" in {
      val (id, token) = newIncremental()
      accept(id, token, WebhookShapes.densestRows.utf8String)
      readable(id, 2)
    }

    "be readable when its rows are the widest a run takes" in {
      val (id, token) = newIncremental()
      (1 to 9).foreach(i => accept(id, token, s"""[{"s":"${"w" * 1999900}"}]"""))
      readable(id, storedRows(id).size)
    }

    "be readable when its column names are the longest the list takes" in {
      val (id, token) = newIncremental()
      val row         = (1 to 290).map(i => s""""k$i${"n" * 2190}":1""").mkString("{", ",", "}")
      (1 to 30).foreach(_ => accept(id, token, s"[$row]"))
      readable(id, storedRows(id).size)
    }
  }

  "a pass-through pipeline over a source at the row cap" should {
    "still arm after its own run" in {
      val (id, token) = newIncremental()
      val pipeline    = pipelineOver(id)
      accept(id, token, numbered(1, 10000))
      rowCountOf(runResult(pipeline)) shouldBe 10000
      await(privilegedDb.run(sqlu"DELETE FROM pipeline_auto_run_debounce WHERE pipeline_id = $pipeline"))
      accept(id, token, numbered(10001, 10))
      eventually(await(privilegedDb.run(
        sql"SELECT count(*) FROM pipeline_auto_run_debounce WHERE pipeline_id = $pipeline".as[Int].head)) == 1)
      val verdict = send(req(HttpMethods.GET, s"/api/pipelines/$pipeline/analyze", userA)).json.fields("costVerdict").asJsObject
      verdict.fields("autoRunnable") shouldBe JsBoolean(true)
      verdict.fields("estimatedRows") shouldBe JsNumber(10000)
    }
  }

  "arming" should {
    "mark every earlier delivery of the source along with the one it arms" in {
      val (id, token) = newIncremental()
      pipelineOver(id)
      accept(id, token, numbered(1, 1))
      accept(id, token, numbered(2, 1))
      await(privilegedDb.run(sqlu"UPDATE webhook_payloads SET run_armed = false WHERE data_source_id = $id"))
      accept(id, token, numbered(3, 1))
      eventually(await(privilegedDb.run(
        sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id AND NOT run_armed".as[Int].head)) == 0)
    }

    "re-arm a source once, with its newest unarmed delivery" in {
      val (id, token) = newIncremental()
      (1 to 3).foreach(i => accept(id, token, numbered(i, 1)))
      await(privilegedDb.run(sqlu"UPDATE webhook_payloads SET run_armed = false, received_at = now() - interval '1 minute' WHERE data_source_id = $id"))
      val repo = new DataSourceRepository(ctx)(system.dispatcher)
      val lost = await(repo.unarmedWebhookDeliveries(Instant.now().minusSeconds(600), Instant.now()))
        .filter(_.sourceId.value == id)
      lost should have size 1
      await(privilegedDb.run(sql"SELECT seq FROM webhook_payloads WHERE id = ${lost.head.payloadId.toString}::uuid".as[Long].head)) shouldBe 3L
    }
  }
}
