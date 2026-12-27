package com.helio.api.routes.sources

import com.helio.domain.model.StoredRowsCap
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookIncrementalFixture
import org.apache.pekko.http.scaladsl.model.HttpMethods
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-606 final review: a source that has dropped OLDER rows was still read whole. The sample says how many rows it holds, so a draft
 *  preview can use it, while runs stay marked partial and say what was dropped. */
class WebhookIncrementalPartialSpec extends WebhookIncrementalFixture {

  // 1,200 rows or 50,000 bytes of stored text, so both sides of the sample's 1,000 can be reached.
  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository =
    new DataSourceRepository(ctx, storedRowsCap = StoredRowsCap.Default.copy(maxRows = 1200, maxBytes = 50000L))(ec)

  /** A source holding the rows `k = 2` and `k = 3`, the row `k = 1` dropped. */
  private def smallDropped(): String = {
    val (id, token) = newIncremental()
    (1 to 3).foreach(k => accept(id, token, s"""[{"k":$k,"tag":"${"t" * 20000}"}]"""))
    stored(id)._3 shouldBe 1L
    id
  }

  private def sample(id: String): JsObject = {
    val reply = send(req(HttpMethods.GET, s"/api/data-sources/$id/sample", userA))
    withClue(reply.body.take(300))(reply.status shouldBe 200)
    reply.json
  }

  "the sample of a source that dropped older rows" should {
    "give the exact count and not be truncated when it holds 1,000 rows or fewer" in {
      val answer = sample(smallDropped())
      answer.fields("rows").asInstanceOf[JsArray].elements should have size 2
      answer.fields("sourceRowCount") shouldBe JsNumber(2)
      answer.fields("truncated") shouldBe JsBoolean(false)
    }

    "give the count it holds and be truncated when that is over 1,000" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 1200))
      accept(id, token, numbered(1201, 1))
      stored(id)._3 shouldBe 1L
      val answer = sample(id)
      answer.fields("rows").asInstanceOf[JsArray].elements should have size 1000
      answer.fields("sourceRowCount") shouldBe JsNumber(1200)
      answer.fields("truncated") shouldBe JsBoolean(true)
    }
  }

  "a pipeline that joins a source which dropped older rows" should {
    def join(secondary: String): JsObject = JsObject(
      "id" -> JsString("j"), "kind" -> JsString("join"), "enabled" -> JsTrue, "position" -> JsNumber(0), "rootId" -> JsString("r"),
      "config" -> JsObject("secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(secondary)),
        "joinKey" -> JsString("k"), "joinType" -> JsString("inner")))

    "have a draft preview from that source's sample, as the editor sends it" in {
      val secondary   = smallDropped()
      val (root, tok) = newHook()
      accept(root, tok, """[{"k":2},{"k":3}]""")
      val pipeline = pipelineOver(root)
      val held     = sample(secondary)
      // The editor marks a source complete when its sample was not truncated, and sends the sample's rows.
      val complete = held.fields("truncated") == JsFalse
      val body = JsObject(
        "roots"   -> JsArray(JsObject("id" -> JsString("r"), "rows" -> sample(root).fields("rows"))),
        "steps"   -> JsArray(join(secondary)),
        "sources" -> JsObject(secondary -> JsObject("rows" -> held.fields("rows"), "complete" -> JsBoolean(complete))))
      val reply = send(req(HttpMethods.POST, s"/api/pipelines/$pipeline/draft-preview", userA, Some(body.compactPrint)))
      withClue(reply.body.take(500))(reply.status shouldBe 200)
      val lines = reply.body.linesIterator.filter(_.nonEmpty).map(_.parseJson.asJsObject).toVector
      lines.filter(_.fields("type") == JsString("unavailable")) shouldBe empty
      val rows = lines.last
      rows.fields("available") shouldBe JsTrue
      rows.fields("count") shouldBe JsNumber(2)
    }

    "still mark the run partial and name the joined source's dropped rows" in {
      val secondary   = smallDropped()
      val (root, tok) = newHook()
      accept(root, tok, """[{"k":2},{"k":3}]""")
      val pipeline = pipelineOver(root)
      val added = send(req(HttpMethods.POST, s"/api/pipelines/$pipeline/steps", userA, Some(JsObject(
        "type" -> JsString("join"), "config" -> join(secondary).fields("config")).compactPrint)))
      withClue(added.body)(added.status shouldBe 201)
      val result = runResult(pipeline)
      result.fields("sourceTruncated") shouldBe JsTrue
      result.fields("truncationNotice").asInstanceOf[JsString].value should include("1 older row has been dropped")
      rowCountOf(result) shouldBe 2
    }
  }
}
