package com.helio.api.routes.sources

import com.helio.domain.engine.PipelineCostEstimator
import com.helio.domain.model.StoredRowsCap
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-606 tasks 1.7, 1.10 and 1.11: the cap is one injected value. At 5 rows the trim, the skipped rows and what a stored run says are
 *  visible row by row. */
class WebhookIncrementalCapSpec extends WebhookIncrementalFixture {

  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository =
    new DataSourceRepository(ctx, storedRowsCap = StoredRowsCap.Default.copy(maxRows = 5))(ec)

  private def ns(rows: Vector[JsValue]): Vector[JsValue] = rows.map(_.asJsObject.fields("n"))
  private def nums(values: Int*): Vector[JsValue]        = values.map(JsNumber(_)).toVector

  private def skipped(id: String): Vector[Int] =
    await(privilegedDb.run(sql"SELECT skipped_rows FROM webhook_payloads WHERE data_source_id = $id ORDER BY seq".as[Int]))

  "the shipped row cap" should {
    "not pass the number of rows up to which a pipeline updates by itself" in {
      StoredRowsCap.Default.maxRows.toLong should be <= PipelineCostEstimator.MaxAutoRunRows
    }
  }

  "a source over its row cap" should {
    "skip the leading rows of the delivery the limit falls in, without rewriting its text" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 4))
      val first = storedPayloads(id).head
      accept(id, token, numbered(5, 3))
      skipped(id) shouldBe Vector(2, 0)
      storedPayloads(id).head shouldBe first
      stored(id)._1 shouldBe 5L
      stored(id)._3 shouldBe 2L
      ns(previewRows(id)) shouldBe nums(3, 4, 5, 6, 7)
      rowCountOf(runResult(pipelineOver(id))) shouldBe 5
      // The rest of the first delivery goes, and only what is left of it is counted.
      accept(id, token, numbered(8, 3))
      skipped(id) shouldBe Vector(1, 0)
      stored(id)._3 shouldBe 5L
      ns(previewRows(id)) shouldBe nums(6, 7, 8, 9, 10)
    }

    "say so in the run's record as in its answer" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 8))
      accept(id, token, numbered(9, 1))
      val pipeline = pipelineOver(id)
      val notice   = runResult(pipeline).fields("truncationNotice").asInstanceOf[JsString].value
      notice should startWith("""Source "hook" keeps only its newest rows: this run read 5, and 4 older rows have been dropped.""")
      notice should include("describe only that partial population")
      val history = send(req(HttpMethods.GET, s"/api/pipelines/$pipeline/run-history", userA))
      history.status shouldBe 200
      val record = history.body.parseJson.asInstanceOf[JsArray].elements.head.asJsObject.fields("truncation").asJsObject
      record.fields("notice") shouldBe JsString(notice)
      val read = record.fields("reads").asInstanceOf[JsArray].elements.head.asJsObject
      read.fields("olderRowsDropped") shouldBe JsNumber(4)
      read.fields("rowCap") shouldBe JsNumber(5)
    }

    "say nothing while it has dropped nothing" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 5))
      val result = runResult(pipelineOver(id))
      result.fields("sourceTruncated") shouldBe JsBoolean(false)
      result.fields.get("truncationNotice") shouldBe None
    }
  }
}
