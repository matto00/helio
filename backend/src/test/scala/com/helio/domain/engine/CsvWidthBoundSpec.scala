package com.helio.domain.engine

import com.helio.services.sources.CsvLimits
import com.helio.testkit.HelioRouteTest
import com.helio.domain.model.{CsvSource, CsvSourceConfig, DataSourceId, UserId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}
import scala.util.Try

/** HEL-578 tasks 6.1/6.2: every CSV reader holds no more cells per data line than the header has columns, and a header wider than
 *  the cell cap is refused even with no rows. These assert the STORED cell count (through the parsers' `maxCells` seam) and the
 *  refusal, never an out-of-memory. */
class CsvWidthBoundSpec extends AnyWordSpec with Matchers with HelioRouteTest with InProcessPipelineEngineSpecSupport {

  private def bytes(s: String): Array[Byte] = s.getBytes(StandardCharsets.UTF_8)
  private val manyCommas: String = "," * 3000000

  private def engineRows(csv: Array[Byte]): Try[Seq[Map[String, Any]]] = {
    val engine = new InProcessPipelineEngine(fileSystem, urlFetch = (_: String, _: String) => Future.successful(Right(csv)))
    val ds = CsvSource(DataSourceId("ds-width"), "width", UserId("00000000-0000-0000-0000-000000000001"), Instant.now(), Instant.now(),
      CsvSourceConfig("csv/ds-width.csv", sourceUrl = Some("https://example.com/data.csv")))
    Try(Await.result(engine.loadRows(ds, null), 30.seconds))
  }

  "the run-path loader" should {
    "store only the header's width of a line of millions of commas" in {
      CsvRowParser.parseCsvLine(manyCommas, 1).size shouldBe 1
      CsvRowParser.parseCsvLine("a,b,c,d", 2) shouldBe Vector("a", "b")
      CsvRowParser.parseCsvLine("a,b", 5) shouldBe Vector("a", "b")
      CsvRowParser.parseCsvLine("", 3) shouldBe Vector("")
    }
    "stop at the cut-off whatever the quotes after it do" in {
      CsvRowParser.parseCsvLine("\"x,y\",2,\"p,q\",\"unclosed, ", 2) shouldBe Vector("x,y", "2")
      CsvRowParser.parseCsvLine("\"x,", 1) shouldBe Vector("x,") // the cut-off cell itself is still read to its end
    }
    "keep, for a data line, no more cells than the header is wide" in {
      CsvRowParser.dataLineCells(manyCommas, 1).size shouldBe 1
      CsvRowParser.dataLineCells("1,2,3", 2) shouldBe Vector("1", "2")
    }
    "read a one-column file with a line of millions of commas as one row" in {
      val rows = engineRows(bytes("a\n" + manyCommas + "\n")).get
      rows should have size 1
      rows.head shouldBe Map("a" -> null)
    }
  }

  "upload inference and preview" should {
    "store only the header's width per data line" in {
      SchemaInferenceEngine.parseRfc4180Row(manyCommas, 1).size shouldBe 1
      SchemaInferenceEngine.parseRfc4180Row(" a , b ,c", 2) shouldBe Vector("a", "b")
    }
    "keep, for a data line, no more cells than the header is wide, padded to it" in {
      SchemaInferenceEngine.csvDataCells(manyCommas, 1).size shouldBe 1
      SchemaInferenceEngine.csvDataCells("1", 3) shouldBe Vector("1", "", "")
      SchemaInferenceEngine.csvDataCells("1,2,3", 2) shouldBe Vector("1", "2")
    }
    "infer the same schema from a ragged file as before" in {
      val schema = SchemaInferenceEngine.fromCsvBytes(bytes("a,b\n1,2,3,4\n5\n"))
      schema.fields.map(f => (f.name, f.nullable)) shouldBe Seq(("a", false), ("b", true))
      SchemaInferenceEngine.fromCsvBytes(bytes("a\n" + manyCommas + "\n")).fields.map(f => (f.name, f.nullable)) shouldBe Seq(("a", true)) // the first cell of a comma line is blank
    }
    "preview rows no wider than the header, and leave a short row short" in {
      val (headers, rows) = SchemaInferenceEngine.parseCsvRowsBytes(bytes("a,b\n1,2,3,4\n5\n\n"))
      headers shouldBe Vector("a", "b")
      rows shouldBe Vector(Vector("1", "2"), Vector("5"))
    }
  }

  "a header wider than the cell cap" should {
    val wide = bytes("," * CsvLimits.maxCells.toInt + "\n") // maxCells + 1 columns, no rows
    val atCap = bytes("," * (CsvLimits.maxCells.toInt - 1) + "\n")

    "be refused by the shared limits with the CSV message, rows or no rows" in {
      CsvLimits.violation(wide) shouldBe Some(CsvLimits.message)
      CsvLimits.violation(bytes(new String(wide, StandardCharsets.UTF_8) + "x\n")) shouldBe Some(CsvLimits.message)
      CsvLimits.violation(atCap) shouldBe None
    }
    "be refused on the run path with the CSV message, and read at the cap" in {
      val failed = engineRows(wide)
      failed.isFailure shouldBe true
      failed.failed.get.getMessage should include(CsvLimits.message)
      engineRows(atCap).isSuccess shouldBe true
    }
  }
}
