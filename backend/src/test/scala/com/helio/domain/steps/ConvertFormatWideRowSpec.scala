package com.helio.domain.steps

import com.helio.testsupport.AllocationProbe
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.util.Try

/** An uneven CSV row is refused without storing the fields past the header's width. */
class ConvertFormatWideRowSpec extends AnyWordSpec with Matchers {

  private val cfg = ConvertFormatConfig("content", "csv", "json", "out")

  private def run(csv: String): Try[Seq[Map[String, Any]]] = Try(ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> csv)), cfg, None))

  // The first call initialises the step's JSON mapper, which allocates megabytes of its own.
  run("a,b\n1,2")

  "a csv -> json read of a very wide row under a narrow header" should {
    "refuse it naming the real column count, storing none of the extra fields" in {
      val fields = 1000000
      val csv    = "a,b\n" + "x," * (fields - 1) + "x\n"
      val (result, bytes) = AllocationProbe.onThisThread(run(csv))
      result.failed.get.getMessage shouldBe s"convertformat csv-malformed: row has $fields column(s), expected 2 (header count)"
      withClue(s"allocated $bytes bytes: ") { bytes should be < 2L * 1024L * 1024L }
    }

    "store no rows after the first uneven one" in {
      val csv = "a,b\n1,2,3\n" + "4,5,6,7\n" * 200000
      val (result, bytes) = AllocationProbe.onThisThread(run(csv))
      result.failed.get.getMessage shouldBe "convertformat csv-malformed: row has 3 column(s), expected 2 (header count)"
      withClue(s"allocated $bytes bytes: ") { bytes should be < 2L * 1024L * 1024L }
    }
  }
}
