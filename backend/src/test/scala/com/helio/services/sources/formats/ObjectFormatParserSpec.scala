package com.helio.services.sources.formats

import com.helio.domain.engine.CsvRowParser
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets

/** HEL-578 D3-D5a, D7, D8: the text formats and the shared bounds. Parquet is in ParquetRowsSpec and the hostile specs. */
class ObjectFormatParserSpec extends AnyWordSpec with Matchers {

  private def b(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)
  private def parse(s: String, f: ObjectFormat, caps: Caps = Caps.Default) = ObjectFormatParser.parse(b(s), f, caps)
  private def left(r: Either[String, Vector[JsValue]]): String = { r.isLeft shouldBe true; r.left.toOption.get }
  private def obj(fields: (String, JsValue)*): JsValue = JsObject(fields: _*)

  "CSV" should {
    "give strings, with blank, quoted-empty and whitespace cells and missing trailing cells null" in {
      parse("a,b,c\n1,,\"x,y\"\n,\"\",  \n7\n", ObjectFormat.Csv) shouldBe Right(Vector(
        obj("a" -> JsString("1"), "b" -> JsNull, "c" -> JsString("x,y")),
        obj("a" -> JsNull, "b" -> JsNull, "c" -> JsNull),
        obj("a" -> JsString("7"), "b" -> JsNull, "c" -> JsNull)
      ))
    }
    "skip blank lines and not trim non-blank cells" in {
      parse("a\n\n  x \n   \n", ObjectFormat.Csv) shouldBe Right(Vector(obj("a" -> JsString("  x "))))
    }
    "read CRLF" in {
      parse("a,b\r\n1,2\r\n", ObjectFormat.Csv) shouldBe Right(Vector(obj("a" -> JsString("1"), "b" -> JsString("2"))))
    }
    "return the same rows as the engine's run-path loader" in {
      val csv = "h1,h2\n a ,\"q\"\"q\"\n,\n"
      val engine = CsvRowParser.loadCsvRowsFromBytes(b(csv))
      val viaLayer = parse(csv, ObjectFormat.Csv).toOption.get.map(_.asJsObject.fields.map { case (k, v) => k -> (v match { case JsString(s) => s; case _ => null }) })
      viaLayer.map(_.toMap) shouldBe engine.map(_.map { case (k, v) => k -> v.asInstanceOf[String] })
    }
    "refuse a header wider than the cell cap even with no rows, accept one at the cap" in {
      val caps = Caps.Default.copy(maxCells = 5)
      left(parse("a,b,c,d,e,f\n", ObjectFormat.Csv, caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Csv, caps)
      left(parse("a,b,c,d,e,f", ObjectFormat.Csv, caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Csv, caps)
      parse("a,b,c,d,e\n", ObjectFormat.Csv, caps) shouldBe Right(Vector.empty)
    }
    "accept a data line longer than the header and keep only the header's columns" in {
      parse("a\n1," + "," * 100000 + "x\n2\n", ObjectFormat.Csv) shouldBe Right(Vector(obj("a" -> JsString("1")), obj("a" -> JsString("2"))))
    }
    "refuse invalid UTF-8, an empty file, a blank header and an unbalanced quote on any line" in {
      left(ObjectFormatParser.parse(Array[Byte](0x61, 0x2c, 0x62, 0x0a, 0xff.toByte), ObjectFormat.Csv)) should include("UTF-8")
      left(parse("", ObjectFormat.Csv)) should include("header")
      left(parse("  \n1,2\n", ObjectFormat.Csv)) should include("header")
      left(parse("a,b\n1,\"2\n", ObjectFormat.Csv)) should (include("CSV") and include("line 2"))
    }
  }

  "JSON" should {
    "select object elements of an array, as schema inference does, and ignore the rest" in {
      parse("""[{"a":1},3,"x",{"a":null,"b":[1,2]}]""", ObjectFormat.Json) shouldBe Right(Vector(
        obj("a" -> JsNumber(1)),
        obj("a" -> JsNull, "b" -> JsArray(JsNumber(1), JsNumber(2)))
      ))
    }
    "treat a single object as the only row and an array without objects as no rows" in {
      parse("""{"a":"x"}""", ObjectFormat.Json) shouldBe Right(Vector(obj("a" -> JsString("x"))))
      parse("[1,2]", ObjectFormat.Json) shouldBe Right(Vector.empty)
    }
    "refuse a scalar top level, malformed JSON and invalid UTF-8" in {
      left(parse("42", ObjectFormat.Json)) should include("JSON")
      left(parse("""[{"a":""", ObjectFormat.Json)) should include("JSON")
      left(ObjectFormatParser.parse(Array[Byte](0x5b, 0xff.toByte), ObjectFormat.Json)) should include("UTF-8")
    }
    "refuse a single row holding more values than the value budget, before parsing" in {
      val caps = Caps.Default.copy(maxJsonValues = 100)
      val wide = """[{"a":[""" + Seq.fill(200)("0").mkString(",") + "]}]"
      left(parse(wide, ObjectFormat.Json, caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Json, caps)
      parse(wide, ObjectFormat.Json, caps.copy(maxJsonValues = 1000)).isRight shouldBe true
    }
    "refuse more rows than the row cap and more cells (rows x top-level keys) than the cell cap" in {
      val rows = "[" + Seq.fill(5)("""{"a":1,"b":2}""").mkString(",") + "]"
      val c1 = Caps.Default.copy(maxRows = 4)
      left(parse(rows, ObjectFormat.Json, c1)) shouldBe ObjectFormatLimits.message(ObjectFormat.Json, c1)
      val c2 = Caps.Default.copy(maxCells = 9)
      left(parse(rows, ObjectFormat.Json, c2)) shouldBe ObjectFormatLimits.message(ObjectFormat.Json, c2)
      parse(rows, ObjectFormat.Json, Caps.Default.copy(maxRows = 5, maxCells = 10)).isRight shouldBe true
    }
  }

  "NDJSON" should {
    "read one object per non-blank line, LF and CRLF, skipping blank lines" in {
      parse("{\"a\":1}\r\n\n  \n{\"a\":2}\n", ObjectFormat.Ndjson) shouldBe Right(Vector(obj("a" -> JsNumber(1)), obj("a" -> JsNumber(2))))
    }
    "name the 1-based line of a line that does not parse or is not an object" in {
      left(parse("{\"a\":1}\n{oops\n", ObjectFormat.Ndjson)) should include("line 2")
      left(parse("{\"a\":1}\n\n[1]\n", ObjectFormat.Ndjson)) should include("line 3")
    }
    "stop at the first row past the row cap, without reading what follows" in {
      val caps = Caps.Default.copy(maxRows = 2)
      // the 4th line is malformed: reaching it would report line 4, not the limit
      val r = parse("{\"a\":1}\n{\"a\":2}\n{\"a\":3}\n{oops\n", ObjectFormat.Ndjson, caps)
      left(r) shouldBe ObjectFormatLimits.message(ObjectFormat.Ndjson, caps)
    }
    "refuse more value-budget than allowed before parsing" in {
      val caps = Caps.Default.copy(maxJsonValues = 5)
      left(parse("{\"a\":[1,2,3,4,5,6,7]}\n", ObjectFormat.Ndjson, caps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Ndjson, caps)
    }
    "refuse invalid UTF-8" in {
      left(ObjectFormatParser.parse(Array[Byte](0x7b, 0xff.toByte), ObjectFormat.Ndjson)) should include("UTF-8")
    }
  }

  "the shared bounds" should {
    "refuse an object over the byte cap for every text format, naming the same limits" in {
      val caps = Caps.Default.copy(maxBytes = 10)
      for (f <- Seq(ObjectFormat.Csv, ObjectFormat.Json, ObjectFormat.Ndjson, ObjectFormat.Parquet))
        withClue(f) { left(ObjectFormatParser.parse(new Array[Byte](11), f, caps)) shouldBe ObjectFormatLimits.message(f, caps) }
    }
    "refuse a CSV over the row or cell cap through the CSV scan" in {
      val csv = "a,b\n1,2\n3,4\n5,6\n"
      val rowCaps = Caps.Default.copy(maxRows = 2)
      left(parse(csv, ObjectFormat.Csv, rowCaps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Csv, rowCaps)
      val cellCaps = Caps.Default.copy(maxCells = 5)
      left(parse(csv, ObjectFormat.Csv, cellCaps)) shouldBe ObjectFormatLimits.message(ObjectFormat.Csv, cellCaps)
      parse(csv, ObjectFormat.Csv, Caps.Default.copy(maxRows = 3, maxCells = 6)).isRight shouldBe true
    }
    "resolve the format from the key when called with an explicit value and an object key" in {
      ObjectFormatParser.parse(b("""{"a":1}"""), None, "x/y.json", Caps.Default) shouldBe Right(Vector(obj("a" -> JsNumber(1))))
      ObjectFormatParser.parse(b("""{"a":1}"""), Some("ndjson"), "x/y.csv", Caps.Default) shouldBe Right(Vector(obj("a" -> JsNumber(1))))
      ObjectFormatParser.parse(b("x"), Some("xml"), "x/y.csv", Caps.Default).isLeft shouldBe true
    }
    "never throw and never put an exception, class name or stack frame in a message" in {
      val inputs: Seq[(Array[Byte], ObjectFormat)] = Seq(
        (Array[Byte](0xff.toByte, 0x00), ObjectFormat.Csv), (b("{{{{"), ObjectFormat.Json), (b("{{{{\n"), ObjectFormat.Ndjson),
        (b("[" * 5000), ObjectFormat.Json), (Array.emptyByteArray, ObjectFormat.Json), (b("PAR1"), ObjectFormat.Parquet),
        (b("a\n\"b"), ObjectFormat.Csv), (b("x"), ObjectFormat.Parquet)
      )
      for ((bytes, f) <- inputs) {
        val r = ObjectFormatParser.parse(bytes, f, Caps.Default, ParquetTestSupport.settings)
        withClue(f) {
          r.isLeft shouldBe true
          val m = r.left.toOption.get
          m should not include "Exception"
          m should not include "at com."
          m should not include "at org."
          m should not include "\n\tat"
          m should not include "Error"
        }
      }
    }
  }
}
