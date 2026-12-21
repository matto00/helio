package com.helio.services.sources.formats

import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-578 D6 (evaluation-1 CR 2): the parent's own checks on what the child printed. A real child's footer checks answer
 *  first, so these use a test child that exits 0 after printing a chosen array (the case where the footer's figures understate
 *  the output: a nested group is a value the footer does not count). Each case breaks exactly one parent-side bound. */
class ParquetParentChecksSpec extends AnyWordSpec with Matchers {

  import ParquetTestSupport.{fixture, settingsFor}

  // 3 rows, 5 cells, 20 JSON values; the child output is capped far above anything printed here
  private val caps   = Caps(maxBytes = 1000000L, maxRows = 3L, maxCells = 5L, maxJsonValues = 20L, maxChildOutputBytes = 100000L)
  private val limits = ObjectFormatLimits.message(ObjectFormat.Parquet, caps)

  private def parseOutput(json: String): Either[String, Vector[JsValue]] =
    ParquetRows.parse(fixture("types_none.parquet"), caps, settingsFor("com.helio.services.sources.formats.PrintChild").copy(extraJvmFlags = Seq(s"-Dtest.output=$json")))

  "the parent's checks on the child's output" should {

    "accept output inside every bound (positive control: the same child, the same caps)" in {
      parseOutput("""[{"a":1,"b":2},{"a":3,"b":4}]""").map(_.size) shouldBe Right(2)
    }

    "refuse output with more JSON values than the budget, before parsing it" in {
      val values = (1 to 30).mkString("[{\"a\":[", ",", "]}]")
      parseOutput(values) shouldBe Left(limits)
    }

    "refuse output with more rows than the row cap" in {
      parseOutput("""[{"a":1},{"a":1},{"a":1},{"a":1}]""") shouldBe Left(limits)
    }

    "refuse output with more cells (rows x fields) than the cell cap" in {
      parseOutput("""[{"a":1,"b":2,"c":3},{"a":1,"b":2,"c":3}]""") shouldBe Left(limits)
    }
  }

  "the child's exit classification" should {
    "call an out-of-memory error out of memory when it is a cause, not only when it is the top exception" in {
      ParquetChildMain.classify(new OutOfMemoryError("direct")) shouldBe ParquetChildMain.ExitOutOfMemory
      ParquetChildMain.classify(new RuntimeException("decode failed", new OutOfMemoryError("heap"))) shouldBe ParquetChildMain.ExitOutOfMemory
    }

    "keep a plain failure invalid and an unsupported operation unsupported (controls for the rule above)" in {
      ParquetChildMain.classify(new RuntimeException("bad page")) shouldBe ParquetChildMain.ExitInvalid
      ParquetChildMain.classify(new UnsupportedOperationException("codec")) shouldBe ParquetChildMain.ExitUnsupported
    }
  }
}
