package com.helio.services.sources.formats

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-578 D2 (format detection) and D7 (one limits message). */
class ObjectFormatSpec extends AnyWordSpec with Matchers {

  "ObjectFormat.resolve" should {

    "let an explicit format win over the extension" in {
      ObjectFormat.resolve(Some("ndjson"), "exports/data.json") shouldBe Right(ObjectFormat.Ndjson)
    }

    "match the explicit format case-insensitively and trimmed" in {
      ObjectFormat.resolve(Some("  PaRqUeT "), "x.csv") shouldBe Right(ObjectFormat.Parquet)
    }

    "treat a blank explicit format as absent" in {
      ObjectFormat.resolve(Some("   "), "a/b.csv") shouldBe Right(ObjectFormat.Csv)
      ObjectFormat.resolve(Some(""), "a/b.jsonl") shouldBe Right(ObjectFormat.Ndjson)
    }

    "use the key's last extension, case-insensitively, when no format is given" in {
      ObjectFormat.resolve(None, "exports/DATA.PARQUET") shouldBe Right(ObjectFormat.Parquet)
      ObjectFormat.resolve(None, "a.b/c.tar.json") shouldBe Right(ObjectFormat.Json)
      ObjectFormat.resolve(None, "x.NdJson") shouldBe Right(ObjectFormat.Ndjson)
      ObjectFormat.resolve(None, "x.jsonl") shouldBe Right(ObjectFormat.Ndjson)
      ObjectFormat.resolve(None, "x.csv") shouldBe Right(ObjectFormat.Csv)
    }

    "refuse an unrecognised explicit format and never fall back to the extension" in {
      val result = ObjectFormat.resolve(Some("xml"), "exports/data.csv")
      result.isLeft shouldBe true
      result.left.toOption.get should (include("xml") and include("csv") and include("json") and include("ndjson") and include("parquet"))
    }

    "ask for a format when the extension is unknown or missing" in {
      for (key <- Seq("exports/data.txt", "exports/data", "dir.csv/data", "")) {
        val result = ObjectFormat.resolve(None, key)
        withClue(key) {
          result.isLeft shouldBe true
          result.left.toOption.get should (include("format") and include("csv") and include("parquet"))
        }
      }
    }
  }

  "ObjectFormatLimits" should {

    val caps = ObjectFormatLimits.Caps(maxBytes = 2097152L, maxRows = 7L, maxCells = 99L, maxJsonValues = 1234L, maxChildOutputBytes = 5L)

    "name the format and every cap in one message" in {
      val msg = ObjectFormatLimits.message(ObjectFormat.Csv, caps)
      msg should (include("CSV") and include("2 MiB") and include("7 rows") and include("99 cells"))
    }

    "also name the JSON value budget for the JSON formats" in {
      ObjectFormatLimits.message(ObjectFormat.Json, caps) should include("1234")
      ObjectFormatLimits.message(ObjectFormat.Ndjson, caps) should include("1234")
    }

    "also name decoded size for Parquet" in {
      ObjectFormatLimits.message(ObjectFormat.Parquet, caps).toLowerCase should (include("decoded") and include("parquet"))
    }

    "default to the CSV byte, row and cell caps, the REST JSON value budget and 40 MiB of child output" in {
      val d = ObjectFormatLimits.Caps.Default
      d.maxBytes shouldBe com.helio.services.sources.CsvLimits.maxBytes
      d.maxRows shouldBe com.helio.services.sources.CsvLimits.maxRows
      d.maxCells shouldBe com.helio.services.sources.CsvLimits.maxCells
      d.maxJsonValues shouldBe com.helio.domain.engine.SourceReadLimits.MaxJsonValues
      d.maxChildOutputBytes shouldBe 41943040L
    }
  }
}
