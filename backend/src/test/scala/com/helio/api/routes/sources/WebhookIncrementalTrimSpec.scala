package com.helio.api.routes.sources

import com.helio.services.sources.WebhookShapes
import com.helio.testsupport.WebhookIncrementalFixture
import spray.json._

/** HEL-606 task 3.2: the three limits of what a source keeps, at their shipped values. The oldest go first and the newest delivery stays whole. */
class WebhookIncrementalTrimSpec extends WebhookIncrementalFixture {

  private val RowCap   = 10000L
  private val ByteCap  = 16L * 1024 * 1024

  private def ns(id: String): Vector[Long] = storedRows(id).map(_.fields("n").asInstanceOf[JsNumber].value.toLongExact)

  "the row cap" should {
    "keep exactly the newest rows when one more row arrives, and report the run as partial" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, RowCap.toInt))
      stored(id)._3 shouldBe 0L
      accept(id, token, numbered(RowCap.toInt + 1, 1))
      stored(id)._1 shouldBe RowCap
      stored(id)._3 shouldBe 1L
      ns(id) shouldBe (2L to RowCap + 1).toVector

      val result = runResult(pipelineOver(id))
      rowCountOf(result) shouldBe RowCap.toInt
      result.fields("sourceTruncated") shouldBe JsBoolean(true)
      result.fields("truncationNotice").asInstanceOf[JsString].value should include(
        """Source "hook" keeps only its newest rows: this run read 10,000, and 1 older row has been dropped.""")
    }

    "cut across a delivery boundary, keeping the newer rows of the delivery it falls in" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, 6000))
      accept(id, token, numbered(6001, 6000))
      ns(id) shouldBe (2001L to 12000L).toVector
      stored(id)._1 shouldBe RowCap
      stored(id)._3 shouldBe 2000L
      tokenStatus(id).fields("stored").asJsObject.fields.keySet should contain("lastDroppedAt")
      // A further delivery drops the rest of the first one and counts only what went now.
      accept(id, token, numbered(12001, 4500))
      ns(id) shouldBe (6501L to 16500L).toVector
      stored(id)._3 shouldBe 6500L
    }
  }

  "the byte cap" should {
    "drop whole oldest deliveries until the stored text fits, and the source still previews and runs" in {
      val (id, token) = newIncremental()
      val text        = "a" * 1900000
      (1 to 9).foreach(i => accept(id, token, s"""[{"n":$i,"s":"$text"}]"""))
      ns(id) shouldBe (2L to 9L).toVector
      val (rows, bytes, dropped) = stored(id)
      rows shouldBe 8L
      bytes should be <= ByteCap
      dropped shouldBe 1L
      previewRows(id) should have size 8
      rowCountOf(runResult(pipelineOver(id))) shouldBe 8
    }
  }

  "the memory cap" should {
    "keep the newest delivery whole when it alone is over it, and drop what came before" in {
      val (id, token) = newIncremental()
      accept(id, token, """[{"b":1}]""")
      accept(id, token, WebhookShapes.densestRows.utf8String)
      stored(id)._1 shouldBe 2L
      stored(id)._3 shouldBe 1L
      storedPayloads(id) should have size 1
      rowCountOf(runResult(pipelineOver(id))) shouldBe 2
    }
  }

  "a delivery that replaces" should {
    "start the dropped count again" in {
      val (id, token) = newIncremental()
      accept(id, token, numbered(1, RowCap.toInt))
      accept(id, token, numbered(1, 5))
      stored(id)._3 shouldBe 5L
      switchMode(id, "replace").status shouldBe 200
      stored(id)._3 shouldBe 5L
      accept(id, token, numbered(1, 2))
      stored(id) shouldBe ((2L, storedPayloads(id).head.length.toLong, 0L))
      runResult(pipelineOver(id)).fields("sourceTruncated") shouldBe JsBoolean(false)
    }
  }
}
