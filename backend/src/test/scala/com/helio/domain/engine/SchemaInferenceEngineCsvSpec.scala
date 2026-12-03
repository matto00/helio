package com.helio.domain.engine

import com.helio.domain.model.DataFieldType
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

class SchemaInferenceEngineCsvSpec extends AnyWordSpec with Matchers {

  import DataFieldType._
  import SchemaInferenceEngine._

  // CSV tests

  "SchemaInferenceEngine.fromCsv" should {

    "use header row as field names" in {
      val csv = "id,name,score\n1,Alice,9.5"
      fromCsv(csv).fields.map(_.name) shouldBe Seq("id", "name", "score")
    }

    // HEL-893 design D1: every CSV column reports StringType, matching what
    // `InProcessPipelineEngine.loadCsvRowsFromBytes` actually materializes (String, always).
    // These scenario names are unchanged from before HEL-893 so the "what a column of this
    // shape used to widen to" story stays legible; only the asserted type changed.
    "infer StringType (was IntegerType) when all values are whole numbers" in {
      val csv = "count\n1\n2\n3"
      fromCsv(csv).fields.head.dataType shouldBe StringType
    }

    "infer StringType (was FloatType) when column contains a decimal" in {
      val csv = "value\n1\n1.5\n3"
      fromCsv(csv).fields.head.dataType shouldBe StringType
    }

    "infer StringType (was BooleanType) when all values are true/false (case-insensitive)" in {
      val csv = "flag\ntrue\nFalse\nTRUE"
      fromCsv(csv).fields.head.dataType shouldBe StringType
    }

    "infer StringType (was TimestampType) when all values match a date pattern" in {
      val csv = "created\n2024-01-01\n2024-06-15"
      fromCsv(csv).fields.head.dataType shouldBe StringType
    }

    "infer StringType for mixed values" in {
      val csv = "mixed\n1\nhello\n3"
      fromCsv(csv).fields.head.dataType shouldBe StringType
    }

    // HEL-1424: was a single-column `"val\n1\n\n3"`. In a one-column file an empty cell IS a blank line,
    // which the row loader skips (no row), so it is no longer evidence of nullability; the blank CELL is
    // now expressed in a two-column file. Same intent, corrected fixture shape.
    "mark field nullable when any cell is empty" in {
      val csv = "val,other\n1,a\n,b\n3,c"
      fromCsv(csv).fields.head.nullable shouldBe true
    }

    "not mark field nullable when no empty cells" in {
      val csv = "val\n1\n2\n3"
      fromCsv(csv).fields.head.nullable shouldBe false
    }

    // HEL-868 task 3.11: pins the JSON/CSV agreement-on-absence claim (design D4) -- a ragged
    // row's missing trailing column already pads to an empty cell and is marked nullable, with
    // no code change to fromCsv required.
    "mark a ragged short row's missing trailing column nullable (agrees with JSON's absence rule)" in {
      val csv = "id,name,score\n1,Alice"
      val schema = fromCsv(csv)
      schema.fields.find(_.name == "score").get.nullable shouldBe true
    }

    // HEL-1424: replaces "cap sampling at 100 rows" (which pinned that a blank at row 101 was NOT seen).
    // Nullability now folds over every data row, so that blank IS seen; type is still StringType.
    "sample every row, not only the first 100 (HEL-1424)" in {
      val dataRows = (1 to 100).map(i => s"$i,x") ++ Seq(",x")
      val csv = "val,other\n" + dataRows.mkString("\n")
      val schema = fromCsv(csv)
      schema.fields.head.dataType shouldBe StringType
      schema.fields.head.nullable shouldBe true
      schema.fields(1).nullable shouldBe false
    }

    "handle a CSV with only a header row" in {
      val csv = "id,name"
      val schema = fromCsv(csv)
      schema.fields.map(_.name) shouldBe Seq("id", "name")
      schema.fields.forall(_.dataType == StringType) shouldBe true
    }

    "return empty schema for empty CSV" in {
      fromCsv("").fields shouldBe empty
    }

    "parse quoted field containing a comma as a single field" in {
      val csv = "name,age\n\"Smith, John\",30"
      val schema = fromCsv(csv)
      schema.fields.map(_.name) shouldBe Seq("name", "age")
      schema.fields.find(_.name == "age").get.dataType shouldBe DataFieldType.StringType
    }

    "unescape double-quotes inside quoted fields" in {
      val csv = "label\n\"say \"\"hello\"\"\""
      val schema = fromCsv(csv)
      schema.fields.head.dataType shouldBe DataFieldType.StringType
    }

    "accept CRLF line endings" in {
      val csv = "id,name\r\n1,Alice\r\n2,Bob"
      val schema = fromCsv(csv)
      schema.fields.map(_.name) shouldBe Seq("id", "name")
      schema.fields.find(_.name == "id").get.dataType shouldBe DataFieldType.StringType
    }
  }

  // HEL-1221: fromCsv/parseCsvRows read a lazy head instead of splitting the whole file; these pin
  // that the observable results match the previous eager `split("\n", -1)` implementation.
  "SchemaInferenceEngine CSV head reading" should {

    // The previous eager implementation, kept here only as the equivalence oracle.
    def eagerLines(csv: String): Array[String] =
      csv.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1).map(_.stripTrailing())

    "parse the same header and rows as the eager split for LF, CRLF and bare-CR files" in {
      val bodies = Seq("a,b\n1,2\n3,4", "a,b\r\n1,2\r\n3,4\r\n", "a,b\r1,2\r3,4", "a,b\n\n1,2\n\n\n3,4\n", "a,b\n1,2\n  \n3,4   ")
      bodies.foreach { csv =>
        val lines = eagerLines(csv)
        val (headers, rows) = parseCsvRows(csv, maxRows = 10)
        headers shouldBe Vector("a", "b")
        rows shouldBe lines.drop(1).filter(_.nonEmpty).take(10).map(l => l.split(",", -1).map(_.trim).toVector).toVector
      }
    }

    "stop reading after maxRows non-empty rows" in {
      val csv = "a\n" + (1 to 1000).mkString("\n")
      parseCsvRows(csv, maxRows = 3)._2 shouldBe Vector(Vector("1"), Vector("2"), Vector("3"))
    }

    "return empty headers and rows for an empty file and a blank header line" in {
      parseCsvRows("") shouldBe ((Vector.empty, Vector.empty))
      parseCsvRows("\n1,2") shouldBe ((Vector.empty, Vector.empty))
      fromCsv("").fields shouldBe empty
      fromCsv("   \n1,2").fields shouldBe empty
    }

    // HEL-1424: was `Seq(true, true)` ("trailing empty line is a sampled empty row"). The row loader
    // (InProcessPipelineEngine) skips blank lines, so that line is not a data row; counting it advertised every
    // column of every newline-terminated CSV as nullable. Deliberate expectation change, not a fixture tweak.
    "not treat the trailing empty line after a final newline as a data row" in {
      fromCsv("a,b\n1,2\n").fields.map(_.nullable) shouldBe Seq(false, false)
    }

    "skip blank and whitespace-only lines but still mark a blank CELL nullable (HEL-1424)" in {
      fromCsv("a,b\n1,2\n\n   \n3,4\n").fields.map(_.nullable) shouldBe Seq(false, false)
      fromCsv("a,b\n1,\n\n3,4\n").fields.map(_.nullable) shouldBe Seq(false, true)
    }

    "report an all-blank column as nullable (HEL-1424)" in {
      fromCsv("id,notes\n1,\n2,\n3,\n").fields.map(f => f.name -> f.nullable) shouldBe Seq("id" -> false, "notes" -> true)
    }

    "see a blank beyond the first hundred data rows (HEL-1424)" in {
      val csv = "id,score\n" + (1 to 150).map(i => if (i == 150) s"$i," else s"$i,x").mkString("\n") + "\n"
      fromCsv(csv).fields.map(f => f.name -> f.nullable) shouldBe Seq("id" -> false, "score" -> true)
      fromCsvBytes(csv.getBytes("UTF-8")) shouldBe fromCsv(csv)
    }

    "infer shallow nullability from JsNull and absent keys (HEL-1424)" in {
      val objs = Vector("""{"a":1,"b":null,"c":1}""", """{"a":2,"b":null}""").map(_.parseJson.asJsObject)
      inferShallowFromJsObjects(objs).map(f => f.name -> f.nullable) shouldBe Seq("a" -> false, "b" -> true, "c" -> true)
    }

    "give byte-input inference and preview identical results to the String input, including multi-byte text" in {
      val bodies = Seq(
        "a,b\n1,2\n3,4",
        "nom,ville\r\nRenée,Zürich\r\n,\r\n東京,大阪\r\n",
        "a\r\n\r\n \r\nx",
        "id\n" + (1 to 300).map(i => if (i == 150) "" else i.toString).mkString("\n")
      )
      bodies.foreach { csv =>
        val bytes = csv.getBytes("UTF-8")
        fromCsvBytes(bytes) shouldBe fromCsv(csv)
        parseCsvRowsBytes(bytes, maxRows = 5) shouldBe parseCsvRows(csv, maxRows = 5)
        parseCsvRowsBytes(bytes, maxRows = 1000) shouldBe parseCsvRows(csv, maxRows = 1000)
      }
    }
  }
}
