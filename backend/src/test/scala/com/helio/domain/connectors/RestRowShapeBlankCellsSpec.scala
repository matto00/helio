package com.helio.domain.connectors

import com.helio.domain.engine.SchemaInferenceEngine
import com.helio.domain.model.{DataFieldType, RowShape}
import com.helio.testsupport.InferenceResults._
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-518: a blank cell inside a `header_row` row (Google sends `""`) reads as `null`; ragged and trailing blanks pad to `null`; the rule is
 *  on the shape, so a source without a `rowShape` keeps `""`. Inference parity goes through the same seam every REST read uses. */
class RestRowShapeBlankCellsSpec extends AnyWordSpec with Matchers {

  private def sheet(rows: String*): JsValue = s"""{"values":[${rows.mkString(",")}]}""".parseJson

  private def shaped(rows: String*): Vector[JsValue] =
    RestRootSelector.bounded(sheet(rows: _*), Some("values"), Some(RowShape.HeaderRow), 1000).toOption.get.rows

  private def inferred(rows: Vector[JsValue]) = SchemaInferenceEngine.inferSchemaFromRows(rows).fields.map(f => f.name -> (f.dataType, f.nullable)).toMap

  "a header_row read" should {
    "read a blank cell inside a row as null, not an empty string" in {
      shaped("""["a","b","c"]""", """[1,"",3]""") shouldBe Vector(JsObject("a" -> JsNumber(1), "b" -> JsNull, "c" -> JsNumber(3)))
    }

    "keep a whitespace-only cell, which is a value someone typed" in {
      shaped("""["a","b"]""", """[" ","x"]""").head.asJsObject.fields("a") shouldBe JsString(" ")
    }

    "pad a ragged row and trailing blanks with null, and ignore cells past the header" in {
      shaped("""["a","b","c"]""", """[1]""", """[1,2,3,4]""", """[1,"",""]""") shouldBe Vector(
        JsObject("a" -> JsNumber(1), "b" -> JsNull, "c" -> JsNull),
        JsObject("a" -> JsNumber(1), "b" -> JsNumber(2), "c" -> JsNumber(3)),
        JsObject("a" -> JsNumber(1), "b" -> JsNull, "c" -> JsNull)
      )
    }

    "read an all-blank row as all null" in {
      shaped("""["a","b"]""", """["",""]""", """[]""") shouldBe Vector(JsObject("a" -> JsNull, "b" -> JsNull), JsObject("a" -> JsNull, "b" -> JsNull))
    }

    "still refuse a blank header cell" in {
      RestRootSelector.bounded(sheet("""["a",""]""", """[1,2]"""), Some("values"), Some(RowShape.HeaderRow), 1000) shouldBe Left("The header cell 2 is empty")
    }

    "infer a column with a blank interior cell as a nullable integer" in {
      inferred(shaped("""["n","s"]""", """[1,"x"]""", """["","y"]""", """[3,"z"]""")) shouldBe
        Map("n" -> ((DataFieldType.IntegerType, true)), "s" -> ((DataFieldType.StringType, false)))
    }

    "infer a mixed-type column the same as the REST objects carrying the same values" in {
      val objects = """[{"m":1},{"m":"two"},{"m":3}]""".parseJson.asInstanceOf[JsArray].elements
      inferred(shaped("""["m"]""", "[1]", """["two"]""", "[3]")) shouldBe inferred(objects)
    }
  }

  "a read without a row shape" should {
    "keep an empty string as it is" in {
      RestRootSelector.bounded("""{"items":[{"a":""}]}""".parseJson, Some("items"), None, 1000).toOption.get.rows shouldBe Vector(JsObject("a" -> JsString("")))
    }
  }
}
