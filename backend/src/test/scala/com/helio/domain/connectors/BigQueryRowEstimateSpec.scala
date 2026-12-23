package com.helio.domain.connectors

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Random

/** HEL-2211, re-expressed by HEL-2218: the estimate of a raw BigQuery row (taken BEFORE the row is built) is never below an independent walk of the
 *  heap the built row holds. The walk below is this spec's own model of the JVM's object sizes (compressed oops: a `String` is 24 B and its array
 *  16 B of header plus a byte a character, two for a string with a character above U+00FF, rounded up to 8; a `JsString` 16 B; a map entry 56 B),
 *  not `RestRowEstimate` and not the constants of `BigQueryRowEstimate`; the measured margin is `BigQueryRowEstimateMarginSpec`. */
class BigQueryRowEstimateSpec extends AnyWordSpec with Matchers {

  private def f(name: String, tpe: String, mode: String = "NULLABLE", sub: Vector[BqField] = Vector.empty) = BqField(name, tpe, mode, sub)
  private def cell(v: JsValue): JsValue = JsObject("v" -> v)
  private def row(cells: JsValue*): JsValue = JsObject("f" -> JsArray(cells.map(cell).toVector))

  private def align8(n: Long): Long = (n + 7L) / 8L * 8L
  private def stringHeap(s: String): Long = 40L + align8(16L + s.length.toLong * (if (s.exists(_ > 'ÿ')) 2L else 1L))

  /** The heap of one value of a built row, walked from the value itself. */
  private def walk(v: JsValue): Long = v match {
    case JsNull | JsTrue | JsFalse => 0L
    case JsString(s)               => stringHeap(s)
    case JsNumber(n)               => 80L + (if (n.precision > 18) 40L + n.precision / 2L else 0L)
    case JsArray(es)               => 24L + es.iterator.map(e => 8L + walk(e)).sum
    case JsObject(m)               => 56L + m.iterator.map { case (k, x) => 56L + stringHeap(k) + walk(x) }.sum
  }

  /** The heap of a built row: its map, and per column an entry (the key is the schema's shared string) and the value. */
  private def built(fields: Vector[BqField], raw: JsValue): Long =
    96L + BigQueryTypes.row(fields, raw).fields.valuesIterator.map(v => 56L + walk(v)).sum
  private def estimate(fields: Vector[BqField], raw: JsValue): Long = BigQueryRowEstimate.rowBytes(fields, raw)
  private def holds(fields: Vector[BqField], raw: JsValue): Unit =
    withClue(s"fields ${fields.toString.take(400)} raw ${raw.toString.take(600)}: ") { estimate(fields, raw) should be >= built(fields, raw) }

  private val Scalars = Vector("STRING", "INT64", "FLOAT64", "NUMERIC", "BIGNUMERIC", "BOOL", "TIMESTAMP", "DATE", "BYTES", "JSON")

  private def pick[A](r: Random, xs: Seq[A]): A = xs(r.nextInt(xs.size))

  private def text(r: Random): String = {
    val alphabet = "abcXYZ019 \"\\\n\t\u0001\u001fé中😀-_.E+"
    val n        = pick(r, Seq(0, 1, 5, 40, 300))
    (1 to n).map(_ => alphabet.charAt(r.nextInt(alphabet.length))).mkString
  }

  private def number(r: Random): String = pick(r, Seq("0", "1", "-12", "3.5", "1.7E9", "1.7e9", "1E-38", "9" * 33 + "E-38", "0." + "0" * 30 + "1", "1" * 60 + "." + "7" * 40, "-" + "5" * 400, "abc", ""))

  private def scalarCell(r: Random, tpe: String): JsValue = r.nextInt(8) match {
    case 0 => JsNull
    case 1 => JsNumber(r.nextInt(1000)) // a non-string cell, passed through as it is
    case 2 => JsBoolean(r.nextBoolean())
    case 3 => JsArray(JsString(text(r)), JsNumber(7)) // an array in a column that is not repeated
    case 4 => JsObject("a" -> JsString(text(r)), "bb" -> JsArray(JsNumber(1), JsNull)) // an object in a column that is not a record
    case _ => tpe match {
      case "STRING" | "DATE" | "BYTES" | "JSON" | "BOOL" => JsString(text(r))
      case _                                              => JsString(number(r))
    }
  }

  private def genField(r: Random, depth: Int, name: String): BqField = {
    val mode = pick(r, Seq("NULLABLE", "REQUIRED", "REPEATED"))
    if (depth < 3 && r.nextInt(3) == 0)
      f(name, pick(r, Seq("RECORD", "STRUCT")), mode, (1 to 1 + r.nextInt(3)).map(i => genField(r, depth + 1, s"${text(r).take(8)}n$i")).toVector)
    else f(name, pick(r, Scalars), mode)
  }

  private def genCell(r: Random, fld: BqField, ignoreRepeated: Boolean = false): JsValue =
    if (r.nextInt(10) == 0) JsNull
    else if (fld.repeated && !ignoreRepeated) JsArray((0 to r.nextInt(4)).map(_ => cell(genCell(r, fld, ignoreRepeated = true))).toVector)
    else if (fld.nested) JsObject("f" -> JsArray(fld.fields.map(s => cell(genCell(r, s))).take(1 + r.nextInt(fld.fields.size)).toVector))
    else scalarCell(r, fld.tpe)

  "BigQueryRowEstimate.rowBytes" should {
    "never be below the walked heap of the built row, over generated shapes" in {
      val r = new Random(2211L)
      (1 to 4000).foreach { _ =>
        val fields = (1 to 1 + r.nextInt(5)).map(i => genField(r, 0, s"c$i")).toVector
        val shown  = if (r.nextInt(8) == 0) r.nextInt(fields.size) else fields.size // a short row: the last cells are missing
        holds(fields, JsObject("f" -> JsArray(fields.take(shown).map(fld => cell(genCell(r, fld))))))
      }
    }

    "cover the named shapes: long numbers, short timestamps, control characters, missing cells and passed-through values" in {
      val fields = Vector(f("n", "NUMERIC"), f("t", "TIMESTAMP"), f("s", "STRING"), f("i", "INT64"), f("late", "STRING"))
      holds(fields, row(JsString("9" * 33 + "E-38"), JsString("1.7E9"), JsString("\u0001" * 20), JsArray(JsNumber(1)), JsNull))
      holds(fields, row(JsString("5" * 400), JsString("0"), JsString("\"\\\n"), JsObject("a" -> JsString("x")), JsNull))
      holds(fields, row(JsString("1")))
    }

    "cover a long number and a short timestamp inside a record, and names that repeat per element" in {
      val inner  = f("amount", "NUMERIC")
      val when   = f("at", "TIMESTAMP")
      val record = f("longlonglongfieldname", "RECORD", "REPEATED", Vector(inner, when))
      val items  = (1 to 50).map(_ => cell(JsObject("f" -> JsArray(cell(JsString("9" * 33 + "E-38")), cell(JsString("1.7E9")))))).toVector
      holds(Vector(record), row(JsArray(items)))
      // names repeat per element, so the text is much longer than the wire row: the estimate must follow the text
      estimate(Vector(record), row(JsArray(items))) should be > 2L * 50 * "longlonglongfieldname".length
    }

    "price a very large Latin-1 cell at 1.10 times its array, before it is built" in {
      val fields = Vector(f("blob", "STRING"))
      estimate(fields, row(JsString("x" * 1000000))) should be >= (1.10 * 1000016).toLong
    }

    "price a very large cell with a character above U+00FF at two bytes a character" in {
      val fields = Vector(f("blob", "STRING"))
      estimate(fields, row(JsString("Ж" * 1000000))) should be >= (1.10 * 2000016).toLong
    }

    "price a long number by its digits, and an INT64 that fails to parse as the text it stays" in {
      estimate(Vector(f("n", "NUMERIC")), row(JsString("5" * 400))) should be >= 400L
      val unparsed = "x" * 500
      BigQueryTypes.row(Vector(f("i", "INT64")), row(JsString(unparsed))).fields("i") shouldBe JsString(unparsed)
      estimate(Vector(f("i", "INT64")), row(JsString(unparsed))) should be >= (1.10 * (40 + 520)).toLong
    }
  }

  "BigQueryRowEstimate.schemaBytes" should {
    "count 200 B per field at any depth plus 2 B per character of its name, type and mode" in {
      val fields = Vector(f("ab", "RECORD", "NULLABLE", Vector(f("c", "STRING"))), f("d", "INT64", "REQUIRED"))
      BigQueryRowEstimate.schemaBytes(fields) shouldBe (200L * 3 + 2L * ("ab".length + "RECORD".length + "NULLABLE".length + "c".length + "STRING".length + "NULLABLE".length + "d".length + "INT64".length + "REQUIRED".length))
    }
  }
}
