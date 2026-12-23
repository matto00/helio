package com.helio.domain.engine

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2215 D1: a reply may produce at most 750,000 different column names, counted where the flattener records a column (a name that is only a
 *  parent, a path classified as a map, and what is inside an array are not columns). */
class ReplyColumnCapSpec extends AnyWordSpec with Matchers {

  private val TooMany =
    "The response has more than 750000 different fields to make columns from; set the root selector to a part of the response with fewer fields, or narrow the response"

  private def flat(n: Int, prefix: String = "f"): JsObject = JsObject((0 until n).map(i => s"$prefix$i" -> (JsNumber(1): JsValue)).toMap)

  "detectMapPaths" should {
    "refuse a reply of 750,001 different columns with the fixed message" in {
      JsonFlattener.detectMapPaths(Vector(flat(750001))) shouldBe Left(TooMany)
    }

    "not refuse a reply of exactly 750,000 different columns" in {
      JsonFlattener.detectMapPaths(Vector(flat(750000))).isRight shouldBe true
    }

    "not count a parent whose own name is not a column" in {
      val parents = (0 until 1000).map(p => s"p$p" -> (JsObject((0 until 750).map(i => s"c$i" -> (JsNumber(1): JsValue)).toMap): JsValue)).toMap
      JsonFlattener.detectMapPaths(Vector(JsObject(parents))).isRight shouldBe true
    }

    "not count the names under a path classified as a map" in {
      val rows = (0 until 5).map(r => JsObject("byId" -> JsObject((0 until 160000).map(i => s"k${r}_$i" -> (JsNumber(1): JsValue)).toMap)))
      JsonFlattener.detectMapPaths(rows) shouldBe Right(Set("byId"))
    }

    "refuse through the schema inference with the same message and quote no name" in {
      val marker = "ZQXMARKERZQX"
      val result = SchemaInferenceEngine.inferSchemaFromRows(Vector(flat(750001, marker)))
      result shouldBe Left(TooMany)
      result.left.toOption.get should not include marker
    }

    "count columns and their name characters, top-level names included, with the map paths" in {
      val row = """{"a":1,"b":{"cc":2,"d":3},"e\"":4}""".parseJson.asJsObject
      JsonFlattener.detectColumns(Vector(row)) shouldBe Right(JsonFlattener.ColumnCounts(Set.empty, 4, 1L + 4L + 3L + 3L))
    }

    "give a message the read-limit classifier recognises" in {
      SourceReadLimits.isLimitError(TooMany) shouldBe true
    }
  }
}
