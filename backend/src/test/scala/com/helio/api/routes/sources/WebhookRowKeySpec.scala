package com.helio.api.routes.sources

import com.helio.domain.model.StoredRowsCap
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.WebhookDedupeFixture
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-609 D4-D6: what a row key does to the rows of deliveries. The store keeps at most 700 rows here. */
class WebhookRowKeySpec extends WebhookDedupeFixture {

  override protected def dataSourceRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DataSourceRepository =
    new DataSourceRepository(ctx, storedRowsCap = StoredRowsCap.Default.copy(maxRows = 700))(ec)

  private def order(id: Int, state: String): String = s"""{"id":$id,"state":"$state"}"""

  private def rowsRead(id: String): Vector[String] =
    runResult(pipelineOver(id)).fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("state").asInstanceOf[JsString].value)

  "a source that keeps the newest row" should {
    "replace the stored row, in the place of the newest" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")))
      accept(id, token, s"[${order(17, "pending")},${order(18, "open")}]")
      val reply = post(id, token, order(17, "paid"))
      reply.status shouldBe 200
      reply.json.fields("rowCount") shouldBe JsNumber(1)
      values(id, "state") shouldBe Vector("\"open\"", "\"paid\"")
      rowsRead(id) shouldBe Vector("open", "paid")
      count(id, "replacedRows") shouldBe 1
      count(id, "leftOutRows") shouldBe 0
    }

    "keep only the last of one delivery's rows with one key, and rewrite a partly dropped delivery" in {
      val (id, token) = newDeduped(Some(rowKey("last", "n")))
      accept(id, token, numbered(1, 400))
      accept(id, token, numbered(401, 400)) // drops n=1..100 by raising the skipped count
      accept(id, token, """[{"n":150},{"n":900,"v":1},{"n":900,"v":2},{"n":5}]""")
      val held = values(id, "n").map(_.toInt)
      held shouldBe (101 to 800).filter(n => n != 150 && n > 102).toVector ++ Vector(150, 900, 5)
      stored(id)._1 shouldBe held.size.toLong
      values(id, "v").last shouldBe "-"
      values(id, "v").takeRight(2).head shouldBe "2"
    }

    "stay at the row limit without dropping another row" in {
      val (id, token) = newDeduped(Some(rowKey("last", "n")))
      accept(id, token, numbered(1, 700))
      accept(id, token, """{"n":3}""")
      stored(id)._1 shouldBe 700
      stored(id)._3 shouldBe 0
      values(id, "n").map(_.toInt) shouldBe (1 to 700).filter(_ != 3).toVector :+ 3
    }

    "replace everything stored" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id")))
      accept(id, token, order(1, "a"))
      accept(id, token, """{"id":1,"state":"b","more":true}""")
      values(id, "state") shouldBe Vector("\"b\"")
      storedPayloads(id).size shouldBe 1
      columns(id).keySet shouldBe Set("id", "state", "more")
    }
  }

  "a source that keeps the first row" should {
    "leave out a row whose key is stored or came earlier" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      accept(id, token, s"[${order(17, "pending")},${order(18, "open")}]")
      val reply = post(id, token, s"[${order(17, "paid")},${order(19, "new")},${order(19, "later")}]")
      reply.status shouldBe 200
      reply.json.fields("rowCount") shouldBe JsNumber(3)
      values(id, "state") shouldBe Vector("\"pending\"", "\"open\"", "\"new\"")
      count(id, "leftOutRows") shouldBe 2
      count(id, "replacedRows") shouldBe 0
    }

    "change nothing for a delivery it holds, even one that would break the column limit" in {
      val (id, token) = newDeduped(Some(rowKey("first", "id")))
      val wide = (1 to 999).map(i => s""""c$i":1""").mkString("""{"id":1,""", ",", "}")
      accept(id, token, wide)
      val before = (storedPayloads(id), storedSchema(id))
      accept(id, token, """{"id":1,"one_more":true}""")
      (storedPayloads(id), storedSchema(id)) shouldBe before
      count(id, "leftOutRows") shouldBe 1
      dedupe(id).keySet should contain("lastUnchangedAt")
      post(id, token, """{"id":2,"one_more":true}""").status shouldBe 422
      count(id, "leftOutRows") shouldBe 1
    }
  }

  "an overlapping window" should {
    for (keep <- Seq("first", "last"))
      s"add only the new rows, and nothing when sent again ($keep)" in {
        val (id, token) = newDeduped(Some(rowKey(keep, "n")))
        accept(id, token, numbered(1, 600))
        accept(id, token, numbered(101, 600))
        stored(id)._1 shouldBe 700
        accept(id, token, numbered(101, 600))
        stored(id)._1 shouldBe 700
        values(id, "n").map(_.toInt).sorted shouldBe (1 to 700).toVector
      }
  }

  "rows without a key, and large numbers" should {
    "be stored, the former counted" in {
      val (id, token) = newDeduped(Some(rowKey("last", "id", "data.ref")))
      accept(id, token, """[{"a":1},{"a":2},{"a":3,"id":null}]""")
      storedRows(id).size shouldBe 3
      count(id, "rowsWithoutKey") shouldBe 3
      accept(id, token, """[{"id":9007199254740992},{"id":9007199254740993}]""")
      storedRows(id).size shouldBe 5
      accept(id, token, """[{"id":9007199254740993,"data":{}}]""")
      storedRows(id).size shouldBe 5
      count(id, "replacedRows") shouldBe 1
    }

    "take a dotted column from a nested object" in {
      val (id, token) = newDeduped(Some(rowKey("first", "data.object.id")))
      accept(id, token, """{"data":{"object":{"id":"a","x":1}}}""")
      accept(id, token, """{"data":{"object":{"id":"a","x":2}}}""")
      storedRows(id).size shouldBe 1
    }
  }

  "a source with no key" should {
    "add every row and send no dedupe block" in {
      val (id, token) = newDeduped(None)
      accept(id, token, order(1, "a"))
      accept(id, token, order(1, "a"))
      storedRows(id).size shouldBe 2
      tokenStatus(id).fields.keySet should not contain "dedupe"
      hashedPayloads(id) shouldBe 0
    }
  }
}
