package com.helio.domain.model

import com.helio.domain.model.{DataSourceKind, ImageSource, ImageSourceConfig, PdfSource, PdfSourceConfig, SqlSourceConfig, DatasetSource, TextSource, TextSourceConfig}
import com.helio.domain.model.{CsvSource, CsvSourceConfig, DataSource, DataSourceId, RestApiConfig, RestSource, SqlSource, UserId}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** Unit tests for the [[DataSource]] ADT.
 *
 *  Verifies that each subtype carries the correct `kind` discriminator and
 *  that pattern matching is exhaustive across the 7 cases. These are
 *  intentionally tiny — repository round-trip is covered by
 *  `DataSourceRepositorySpec`, and JSON wire shape is covered by
 *  `AggregatorRegressionSpec`. */
class DataSourceSpec extends AnyWordSpec with Matchers {

  private val now    = Instant.parse("2026-05-14T00:00:00Z")
  private val owner  = UserId("00000000-0000-0000-0000-000000000001")
  private val id     = DataSourceId("ds-1")

  "DataSource ADT" should {

    "CsvSource carries kind 'csv'" in {
      val ds: DataSource = CsvSource(id, "csv-src", owner, now, now, CsvSourceConfig("uploads/test.csv"))
      ds.kind shouldBe "csv"
    }

    "RestSource carries kind 'rest_api'" in {
      val ds: DataSource = RestSource(id, "rest-src", owner, now, now,
        RestApiConfig(connectorId = "conn-1", endpoint = "https://example.test", method = "GET"))
      ds.kind shouldBe "rest_api"
    }

    "SqlSource carries kind 'sql'" in {
      val ds: DataSource = SqlSource(id, "sql-src", owner, now, now,
        SqlSourceConfig("postgresql", "host", 5432, "db", "u", "p", "SELECT 1"))
      ds.kind shouldBe "sql"
    }

    "DatasetSource carries kind 'dataset'" in {
      val ds: DataSource = DatasetSource(id, "static-src", owner, now, now)
      ds.kind shouldBe "dataset"
    }

    "TextSource carries kind 'text'" in {
      val ds: DataSource = TextSource(id, "text-src", owner, now, now, TextSourceConfig("text/ds-1.txt", None))
      ds.kind shouldBe "text"
    }

    "PdfSource carries kind 'pdf'" in {
      val ds: DataSource = PdfSource(id, "pdf-src", owner, now, now, PdfSourceConfig("pdf/ds-1.pdf", None))
      ds.kind shouldBe "pdf"
    }

    "ImageSource carries kind 'image'" in {
      val ds: DataSource = ImageSource(id, "image-src", owner, now, now, ImageSourceConfig("image/ds-1.png", None))
      ds.kind shouldBe "image"
    }

    "exhaustive pattern matching covers all 8 subtypes" in {
      def describe(ds: DataSource): String = ds match {
        case c: CsvSource    => s"csv:${c.config.path}"
        case r: RestSource   => s"rest:${r.config.connectorId}"
        case s: SqlSource    => s"sql:${s.config.query}"
        case b: BigQuerySource => s"bigquery:${b.config.projectId}"
        case _: DatasetSource => "dataset"
        case t: TextSource   => s"text:${t.config.path}"
        case p: PdfSource    => s"pdf:${p.config.path}"
        case i: ImageSource  => s"image:${i.config.path}"
      }
      describe(CsvSource(id, "n", owner, now, now, CsvSourceConfig("p")))                                              shouldBe "csv:p"
      describe(RestSource(id, "n", owner, now, now, RestApiConfig(connectorId = "u")))                                          shouldBe "rest:u"
      describe(SqlSource(id, "n", owner, now, now, SqlSourceConfig("pg", "h", 1, "d", "u", "pw", "Q")))                  shouldBe "sql:Q"
      describe(DatasetSource(id, "n", owner, now, now))                                                                  shouldBe "dataset"
      describe(TextSource(id, "n", owner, now, now, TextSourceConfig("text/p.txt", Some("https://example.com/p.txt")))) shouldBe "text:text/p.txt"
      describe(PdfSource(id, "n", owner, now, now, PdfSourceConfig("pdf/p.pdf", Some("https://example.com/p.pdf"))))    shouldBe "pdf:pdf/p.pdf"
      describe(ImageSource(id, "n", owner, now, now, ImageSourceConfig("image/p.png", Some("https://example.com/p.png")))) shouldBe "image:image/p.png"
    }
  }

  "DataSourceKind" should {

    "round-trip valid kind strings via parseKind" in {
      DataSourceKind.parseKind("csv")      shouldBe Right("csv")
      DataSourceKind.parseKind("rest_api") shouldBe Right("rest_api")
      DataSourceKind.parseKind("sql")      shouldBe Right("sql")
      DataSourceKind.parseKind("dataset")   shouldBe Right("dataset")
      DataSourceKind.parseKind("text")     shouldBe Right("text")
      DataSourceKind.parseKind("pdf")      shouldBe Right("pdf")
      DataSourceKind.parseKind("image")    shouldBe Right("image")
    }

    "reject unknown kind strings" in {
      DataSourceKind.parseKind("unknown") should matchPattern { case Left(_) => }
    }
  }
}
