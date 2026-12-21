package com.helio.domain.engine

import com.helio.testsupport.{CountingJsObject, FieldCounter}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2212 D4: classifying a batch looks at each field of each row a fixed number of times per nesting level. Counted in fields looked up or handed out by
 *  iteration (no clock): on today's code every row is searched for every distinct name, so the count is rows x names. */
class ClassifyWorkSpec extends AnyWordSpec with Matchers {

  /** `rows` rows with `fields` fields each; no two rows share a name at any level (a nested object of `fields / 2` own fields under a name of its own). */
  private def ownNames(rows: Int, fields: Int, counter: FieldCounter): Vector[JsObject] =
    Vector.tabulate(rows) { r =>
      val flat   = (0 until fields / 2).map(i => s"r${r}_f$i" -> (JsNumber(i): JsValue))
      val nested = s"r${r}_obj" -> (JsObject((0 until fields / 2).map(i => s"r${r}_n$i" -> (JsNumber(i): JsValue)): _*): JsValue)
      CountingJsObject.counting(counter, JsObject((flat :+ nested): _*))
    }

  private def touched(rows: Int, fields: Int): (Long, Int) = {
    val counter = new FieldCounter
    val batch   = ownNames(rows, fields, counter)
    val total   = rows * (fields + 1)
    JsonFlattener.detectMapPaths(batch).isRight shouldBe true
    (counter.count, total)
  }

  "detectMapPaths over rows that share no field name" should {
    "touch a number of fields in step with the fields, at two sizes" in {
      val (small, smallTotal) = touched(rows = 300, fields = 10)
      val (large, largeTotal) = touched(rows = 600, fields = 10)
      withClue(s"300 rows: $small touches for $smallTotal fields; 600 rows: $large touches for $largeTotal fields: ") {
        small should be <= (8L * smallTotal)
        large should be <= (8L * largeTotal)
        // doubling the rows must not much more than double the work
        large should be <= (small * 5L / 2L)
      }
    }

    "give the same classification as rows x names would (guard: a map is still found)" in {
      val rows = (0 until 40).map(i => JsObject("byId" -> JsObject(s"id_$i" -> JsNumber(i), s"other_$i" -> JsNumber(i))): JsObject).toVector
      JsonFlattener.detectMapPaths(rows) shouldBe Right(Set("byId"))
    }
  }
}
