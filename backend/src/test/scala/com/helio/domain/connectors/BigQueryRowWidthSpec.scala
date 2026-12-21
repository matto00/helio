package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** A BigQuery result row is built in time linear in its column count (the query's author picks the column count), and keeps the result's column order. */
class BigQueryRowWidthSpec extends AnyWordSpec with Matchers {

  private def fields(count: Int): Vector[BqField] = (1 to count).map(i => BqField(s"c$i", "STRING", "NULLABLE", Vector.empty)).toVector

  private def tableRow(count: Int): JsValue =
    JsObject("f" -> JsArray((1 to count).map(i => JsObject("v" -> JsString(s"v$i"))).toVector))

  "BigQueryTypes.row" should {
    "keep the result's column order for a row of any width" in {
      Seq(3, 5, 40, 1000).foreach { n =>
        val built = BigQueryTypes.row(fields(n), tableRow(n))
        built.fields.keys.toVector shouldBe (1 to n).map(i => s"c$i").toVector
        built.fields("c" + n) shouldBe JsString(s"v$n")
      }
    }

    "pad a short row with null and ignore a cell past the last column" in {
      BigQueryTypes.row(fields(3), tableRow(2)).fields("c3") shouldBe JsNull
      BigQueryTypes.row(fields(2), tableRow(4)).fields.keys.toVector shouldBe Vector("c1", "c2")
    }

    "build 20,000 columns x 5 rows in under 750 ms after warm-up (linear in the columns)" in {
      val columns = fields(20000)
      val cells   = tableRow(20000)
      BigQueryTypes.row(columns, cells)
      val start = System.nanoTime()
      (1 to 5).foreach(_ => BigQueryTypes.row(columns, cells))
      val ms = (System.nanoTime() - start) / 1000000
      withClue(s"took $ms ms: ")(ms should be < 750L)
    }
  }
}
