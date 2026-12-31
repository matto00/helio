package com.helio.services.sources

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.ColumnSettings
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant

/** HEL-2330: every key a config edit can change, per kind, sorted into shaping the columns or not. A new editable key fails here until
 *  someone decides which it is. */
class ColumnSettingsSpec extends AnyWordSpec with Matchers {

  private val id    = DataSourceId("s")
  private val owner = UserId("00000000-0000-0000-0000-000000000001")
  private val now   = Instant.EPOCH
  private val cred  = ConnectorCredentialId("cred")

  private val cases: Seq[(String, DataSource, Set[String], Set[String])] = Seq(
    ("rest_api", RestSource(id, "r", owner, now, now, RestApiConfig(connectorId = "c")), SourceConfigEditService.RestEditable,
      Set("pagination", "rateLimit", "rowCap", "maxResponseBytes")),
    ("sql", SqlSource(id, "s", owner, now, now, SqlSourceConfig("postgresql", "h", 1, "d", "u", "p", "q")), SourceConfigEditService.SqlEditable,
      Set("rowCap", "tlsMode")),
    ("bigquery", BigQuerySource(id, "b", owner, now, now, BigQuerySourceConfig("p", credentialId = cred, clientEmail = "e")),
      WarehouseSourceConfigEdit.BigQueryEditable, Set("rowCap")),
    ("snowflake", SnowflakeSource(id, "f", owner, now, now, SnowflakeSourceConfig("a", "u", "w", "r", "q", credentialId = cred)),
      WarehouseSourceConfigEdit.SnowflakeEditable, Set("rowCap")),
    ("gcs", GcsSource(id, "g", owner, now, now, GcsSourceConfig("b", "k", credentialId = cred, clientEmail = "e")), ObjectSourceConfigEdit.Editable, Set.empty),
    ("s3", S3Source(id, "x", owner, now, now, S3SourceConfig("b", "k", "r", credentialId = cred)), ObjectSourceConfigEdit.Editable, Set.empty)
  )

  "ColumnSettings" should {
    cases.foreach { case (kind, source, editable, tuning) =>
      s"sort every editable key of a $kind source" in {
        editable.filterNot(ColumnSettings.shapes(source, _)) shouldBe tuning
        ColumnSettings.notShaping(source) shouldBe tuning
      }
    }

    // HEL-2279 D9: a column read begun before a switch of mode or column is refused at the write.
    "take a SQL source's sync mode and cursor column as shaping its columns" in {
      val sql = cases(1)._2
      val old = """{"query":"q"}"""
      ColumnSettings.same(sql, old, """{"query":"q","syncMode":"incremental","cursorColumn":"id"}""") shouldBe false
      ColumnSettings.same(sql, """{"query":"q","cursorColumn":"id"}""", """{"query":"q","cursorColumn":"at"}""") shouldBe false
    }

    "compare two configs on the shaping settings only" in {
      val rest = cases.head._2
      ColumnSettings.same(rest, """{"endpoint":"/a","rowCap":1}""", """{"rowCap":2,"endpoint":"/a","maxResponseBytes":3}""") shouldBe true
      ColumnSettings.same(rest, """{"endpoint":"/a"}""", """{"endpoint":"/b"}""") shouldBe false
      ColumnSettings.same(rest, """{"endpoint":"/a"}""", """{"endpoint":"/a","body":"x"}""") shouldBe false
    }
  }
}
