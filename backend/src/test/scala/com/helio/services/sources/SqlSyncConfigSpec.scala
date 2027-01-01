package com.helio.services.sources

import com.helio.api.protocols.sources.{DataSourceConfigCodec, SqlSourceConfigPayload}
import com.helio.domain.connectors.SqlSyncMessages
import com.helio.domain.model.{SqlSourceConfig, WebhookSyncMode}
import com.helio.services.ServiceError
import org.scalatest.EitherValues
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.util.Success

/** HEL-2279 D1: a SQL source's sync settings in its stored config and in the rules a create or an edit applies. */
class SqlSyncConfigSpec extends AnyWordSpec with Matchers with EitherValues {

  private val replaceStored =
    """{"database":"d","dialect":"postgresql","host":"db.example.com","password":"not-a-real-password","port":5432,"query":"SELECT 1 LIMIT 5","rowCap":7,"tlsMode":"verify","user":"u"}"""

  private val payload = SqlSourceConfigPayload("postgresql", "db.example.com", 5432, "d", "u", "not-a-real-password", "SELECT * FROM t")

  private def save(p: SqlSourceConfigPayload): Either[ServiceError, SqlSourceConfig] =
    SourceConfigValidation.sql(p, _ => Success(Array(InetAddress.getByName("93.184.216.34"))), (_, _) => false)

  private def refusal(p: SqlSourceConfigPayload): String = save(p).left.value match {
    case ServiceError.BadRequest(message) => message
    case other                            => fail(s"expected a 400, got $other")
  }

  private def incremental(column: Option[String], query: String = "SELECT * FROM t") =
    payload.copy(query = query, syncMode = Some("incremental"), cursorColumn = column)

  "a stored SQL config" should {
    "stay byte for byte when it has no sync settings" in {
      val config = DataSourceConfigCodec.decodeSql(replaceStored)
      config.syncMode shouldBe None
      config.incremental shouldBe false
      DataSourceConfigCodec.encodeSql(config) shouldBe replaceStored
    }

    "keep the mode and the column of an incremental source" in {
      val stored = """{"cursorColumn":"id","database":"d","dialect":"mysql","host":"h","password":"","port":3306,"query":"SELECT 1","syncMode":"incremental","tlsMode":"verify","user":"u"}"""
      val config = DataSourceConfigCodec.decodeSql(stored)
      config.syncMode shouldBe Some(WebhookSyncMode.Incremental)
      config.cursorColumn shouldBe Some("id")
      config.incremental shouldBe true
      DataSourceConfigCodec.decodeSql(DataSourceConfigCodec.encodeSql(config)) shouldBe config
    }

    "read a stored `replace`, or a mode it does not know, as absent" in Vector("replace", "later").foreach { mode =>
      DataSourceConfigCodec.decodeSql(replaceStored.dropRight(1) + s""","syncMode":"$mode"}""").syncMode shouldBe None
    }
  }

  "saving a SQL source" should {
    "keep `replace` as absent, and leave its query alone" in {
      val saved = save(payload.copy(query = "SELECT * FROM t LIMIT 5", syncMode = Some("replace"))).value
      saved.syncMode shouldBe None
      SqlSourceConfigPayload.fromDomain(saved).syncMode shouldBe None
      save(payload).value.cursorColumn shouldBe None
    }

    "store `incremental` with its column" in {
      val saved = save(incremental(Some("updated_at"))).value
      saved.syncMode shouldBe Some("incremental")
      saved.cursorColumn shouldBe Some("updated_at")
      SqlSourceConfigPayload.fromDomain(saved).cursorColumn shouldBe Some("updated_at")
    }

    "refuse a mode it does not know" in {
      refusal(payload.copy(syncMode = Some("later"))) shouldBe WebhookSyncMode.InvalidMessage
    }

    "refuse `incremental` without a column, and a column without `incremental`" in {
      refusal(incremental(None)) shouldBe SqlSyncMessages.NoColumn
      refusal(incremental(Some("  "))) shouldBe SqlSyncMessages.NoColumn
      refusal(payload.copy(cursorColumn = Some("id"))) shouldBe SqlSyncMessages.ColumnWithoutMode
      refusal(payload.copy(cursorColumn = Some("id"), syncMode = Some("replace"))) shouldBe SqlSyncMessages.ColumnWithoutMode
    }

    "refuse an incremental query that cannot be read in parts" in {
      refusal(incremental(Some("id"), "SELECT * FROM t ORDER BY id LIMIT 100")) shouldBe SqlSyncMessages.Limited
      refusal(incremental(Some("id"), "SELECT (1")) shouldBe SqlSyncMessages.Parentheses
    }
  }

  "inferring or testing" should {
    "not ask for a column, which is picked from the inferred ones" in {
      SqlSourceConfigPayload.toDomainChecked(incremental(None)).value.incremental shouldBe true
    }
  }
}
