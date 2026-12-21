package com.helio.domain.engine

import com.helio.domain.model.{CsvSource, CsvSourceConfig, DataSourceId, UserId}
import com.helio.testkit.HelioRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.charset.StandardCharsets
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** HEL-578 task 1.1: pins the rows the engine's CSV loader (the run path) produces, through the existing engine entry
 *  point (`loadRows` on a URL-backed CSV source, whose bytes come from the `urlFetch` seam). The loader moves to
 *  `CsvRowParser` in this change; these cases must stay green on the unmoved code and after the move, and a changed
 *  loader must turn them red. */
class CsvRowParserCharacterizationSpec extends AnyWordSpec with Matchers with HelioRouteTest with InProcessPipelineEngineSpecSupport {

  private def rowsOf(csv: String): Seq[Map[String, Any]] = {
    val engine = new InProcessPipelineEngine(
      fileSystem,
      urlFetch = (_: String, _: String) => Future.successful(Right(csv.getBytes(StandardCharsets.UTF_8)))
    )
    val ds = CsvSource(
      id        = DataSourceId("ds-csv-characterization"),
      name      = "characterization",
      ownerId   = UserId("00000000-0000-0000-0000-000000000001"),
      createdAt = Instant.now(),
      updatedAt = Instant.now(),
      config    = CsvSourceConfig("csv/ds-csv-characterization.csv", sourceUrl = Some("https://example.com/data.csv"))
    )
    Await.result(engine.loadRows(ds, null), 5.seconds)
  }

  "the engine CSV loader" should {

    "read plain rows as strings keyed by the header" in {
      rowsOf("a,b\n1,2\n3,4") shouldBe Seq(Map("a" -> "1", "b" -> "2"), Map("a" -> "3", "b" -> "4"))
    }

    "turn empty, quoted-empty and whitespace-only cells into null" in {
      rowsOf("a,b,c\n,\"\",   \n") shouldBe Seq(Map("a" -> null, "b" -> null, "c" -> null))
    }

    "pad a short row with null" in {
      rowsOf("a,b,c\n1\n1,2") shouldBe Seq(Map("a" -> "1", "b" -> null, "c" -> null), Map("a" -> "1", "b" -> "2", "c" -> null))
    }

    "skip blank and whitespace-only lines" in {
      rowsOf("a,b\n\n1,2\n   \n\t\n3,4\n") shouldBe Seq(Map("a" -> "1", "b" -> "2"), Map("a" -> "3", "b" -> "4"))
    }

    "read quoted cells with commas and doubled quotes" in {
      rowsOf("a,b\n\"x,y\",\"say \"\"hi\"\"\"") shouldBe Seq(Map("a" -> "x,y", "b" -> "say \"hi\""))
    }

    "read CRLF and CR line breaks like LF" in {
      rowsOf("a,b\r\n1,2\r\n3,4\r5,6") shouldBe Seq(
        Map("a" -> "1", "b" -> "2"),
        Map("a" -> "3", "b" -> "4"),
        Map("a" -> "5", "b" -> "6")
      )
    }

    "not trim non-blank cells" in {
      rowsOf("a,b\n  x ,\ty") shouldBe Seq(Map("a" -> "  x ", "b" -> "\ty"))
    }

    "give a header-only file no rows and an empty file no rows" in {
      rowsOf("a,b\n") shouldBe Seq.empty
      rowsOf("") shouldBe Seq.empty
    }

    // HEL-578 tasks 6.x: the bound on stored cells must not change a single row. Green before and after.
    "drop the cells of a line longer than the header, whatever they hold" in {
      rowsOf("a,b\n1,2,3,4\n5,6,,,,\n") shouldBe Seq(Map("a" -> "1", "b" -> "2"), Map("a" -> "5", "b" -> "6"))
    }

    "read a quoted cell before the cut-off that holds commas, and drop a quoted cell past it that does too" in {
      rowsOf("a,b\n\"x,y\",2,\"p,q\",\"say \"\"hi, you\"\"\"\n") shouldBe Seq(Map("a" -> "x,y", "b" -> "2"))
    }

    "read a quote that opens past the cut-off and never closes without touching the kept cells" in {
      rowsOf("a\n1,\"never closed, still dropped\n2\n") shouldBe Seq(Map("a" -> "1"), Map("a" -> "2"))
    }

    "pad a short row and drop the extras of a long one in the same file" in {
      rowsOf("a,b,c\n1\n1,2,3,4,5\n,,\n") shouldBe Seq(
        Map("a" -> "1", "b" -> null, "c" -> null),
        Map("a" -> "1", "b" -> "2", "c" -> "3"),
        Map("a" -> null, "b" -> null, "c" -> null)
      )
    }

    "key a row by the last of two equal header names, as Map.toMap does" in {
      rowsOf("a,a\n1,2") shouldBe Seq(Map("a" -> "2"))
    }
  }
}
