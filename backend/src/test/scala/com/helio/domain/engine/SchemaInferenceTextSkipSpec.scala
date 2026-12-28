package com.helio.domain.engine

import com.helio.domain.model.{DataFieldType, InferredField}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Random

/** HEL-2284: inference stops typing a column's values once the column is text. The reference below types every value, so the two agree only if
 *  stopping changes no name, type or nullability. */
class SchemaInferenceTextSkipSpec extends AnyWordSpec with Matchers {

  /** The unskipped rule: each value typed on its own (`columnType` over one value), all of them joined, string where two types do not join. */
  private def reference(rows: Vector[JsObject]): Seq[InferredField] = {
    val mapPaths = JsonFlattener.detectMapPaths(rows).fold(fail(_), identity)
    val values   = rows.flatMap(JsonFlattener.leaves(_, mapPaths))
    values.groupMap(_._1)(_._2).toSeq.sortBy(_._1).map { case (path, seen) =>
      val present = seen.filterNot(_ == JsNull)
      val types   = present.flatMap(v => SchemaInferenceEngine.columnType(Iterator(v)))
      val joined  = types.reduceOption((a, b) => SchemaInferenceEngine.join(a, b).getOrElse(DataFieldType.StringType))
      InferredField(path, SchemaInferenceEngine.displayName(path), joined.getOrElse(DataFieldType.StringType), nullable = present.size < rows.size)
    }
  }

  private def engine(rows: Vector[JsObject]): Seq[InferredField] = SchemaInferenceEngine.inferSchemaFromRows(rows).fold(fail(_), _.fields)

  private val text    = JsString("soon")
  private val date    = JsString("2026-01-31")
  private val array   = JsArray(JsNumber(1))
  private val dates   = Vector(date, JsString("01/31/2026"), JsString("2026-01-31T10:00:00"), JsString("2026-01-31T10:00:00Z"))
  private val numbers = Vector(JsNumber(1), JsNumber(2.5), JsNumber(-7))

  /** `None` is a row without the field. */
  private val pools: Vector[Vector[Option[JsValue]]] = Vector(
    Vector(Some(text), Some(JsString("")), Some(JsString(" "))),
    dates.map(Some(_)),
    numbers.map(Some(_)),
    Vector(Some(JsTrue), Some(JsFalse)),
    Vector(Some(array), Some(JsArray())),
    Vector(Some(JsNull), None),
    Vector(Some(JsObject("in" -> text)), Some(JsObject("in" -> date)), Some(JsObject("in" -> JsNumber(1))))
  )

  /** Named columns, each `first` in the first half of the rows and `then` in the second. */
  private val ordered: Seq[(String, JsValue, JsValue)] = Seq(
    ("textThenDates", text, date),
    ("datesThenText", date, text),
    ("numbersThenText", JsNumber(1), text),
    ("textThenNumbers", text, JsNumber(1)),
    ("arrayThenDate", array, date),
    ("dateThenArray", date, array),
    ("textThenNull", text, JsNull),
    ("nullThenText", JsNull, text),
    ("boolThenText", JsTrue, text),
    ("integerThenFloat", JsNumber(1), JsNumber(1.5))
  )

  "inference" should {
    "give the reference's columns for each ordering of two kinds of value" in {
      val rows = (0 until 20).map(i => JsObject(ordered.map { case (name, first, second) => name -> (if (i < 10) first else second) }.toMap)).toVector
      engine(rows) shouldBe reference(rows)
    }

    "give the reference's columns over generated rows" in {
      (1 to 200).foreach { seed =>
        val random = new Random(seed)
        // Each column draws from one to three pools, the first half of the rows from the first of them more often.
        val columns = (0 until 8).map(c => s"c$c" -> Vector.fill(1 + random.nextInt(3))(pools(random.nextInt(pools.size))))
        val rows = (0 until 1 + random.nextInt(30)).map { _ =>
          JsObject(columns.flatMap { case (name, from) =>
            val pool = from(random.nextInt(from.size))
            pool(random.nextInt(pool.size)).map(name -> _)
          }.toMap)
        }.toVector
        withClue(s"seed $seed: ")(engine(rows) shouldBe reference(rows))
      }
    }
  }
}
