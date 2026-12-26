package com.helio.api.routes.sources

import com.helio.domain.model.StoredRowsCap
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineAutoRunDebounceRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-606 design D8, task 3.7: why the cap is not 25,000. With that cap injected, a pass-through pipeline stops updating by itself after
 *  its first run past 10,000 rows. */
class WebhookIncrementalAutoRunLimitSpec extends WebhookIncrementalFixture {

  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository =
    new DataSourceRepository(ctx, storedRowsCap = StoredRowsCap.Default.copy(maxRows = 25000))(ec)
  override protected def autoRunDebounceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineAutoRunDebounceRepository =
    new PipelineAutoRunDebounceRepository(ctx)(ec)

  "a pass-through pipeline over a source holding more than 10,000 rows" should {
    "not be armed by a further delivery once it has run" in {
      val (id, token) = newIncremental()
      val pipeline    = pipelineOver(id)
      accept(id, token, numbered(1, 10000))
      accept(id, token, numbered(10001, 2000))
      rowCountOf(runResult(pipeline)) shouldBe 12000
      await(privilegedDb.run(sqlu"DELETE FROM pipeline_auto_run_debounce WHERE pipeline_id = $pipeline"))
      accept(id, token, numbered(12001, 1))
      eventually(await(privilegedDb.run(
        sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $id AND NOT run_armed".as[Int].head)) == 0)
      await(privilegedDb.run(sql"SELECT count(*) FROM pipeline_auto_run_debounce WHERE pipeline_id = $pipeline".as[Int].head)) shouldBe 0
      val verdict = send(req(HttpMethods.GET, s"/api/pipelines/$pipeline/analyze", userA)).json.fields("costVerdict").asJsObject
      verdict.fields("autoRunnable") shouldBe JsBoolean(false)
      verdict.toString should include("rows-above-threshold")
    }
  }
}
