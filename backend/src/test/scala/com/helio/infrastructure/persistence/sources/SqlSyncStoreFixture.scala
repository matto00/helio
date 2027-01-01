package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.DataSourceConfigCodec
import com.helio.domain.connectors.SqlCursorValue
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.math.{BigDecimal => JBigDecimal}
import java.time.Instant
import java.util.UUID
import scala.collection.immutable.TreeSet

/** HEL-2279: an incremental SQL source in a real database, and syncs of it written as the sync service writes them. */
trait SqlSyncStoreFixture extends DataSourceRepositorySupport { this: AnyWordSpec with Matchers =>

  /** Small, so that trimming is reached with a few rows. */
  protected val rowLimit = 5

  override def beforeAll(): Unit = {
    super.beforeAll()
    repo = new DataSourceRepository(new DbContext(db, db), storedRowsCap = StoredRowsCap.Default.copy(maxRows = rowLimit))
  }

  protected val replaceConfig: SqlSourceConfig =
    SqlSourceConfig("postgresql", "db.example.com", 5432, "d", "u", "not-a-real-password", "SELECT * FROM t")
  protected val incrementalConfig: SqlSourceConfig =
    replaceConfig.copy(syncMode = Some(WebhookSyncMode.Incremental), cursorColumn = Some("id"))

  protected def newSource(config: SqlSourceConfig = incrementalConfig): SqlSource = {
    val now    = Instant.now()
    val source = SqlSource(DataSourceId(UUID.randomUUID().toString), "s", owner1, now, now, config = config)
    await(repo.insert(source, user1))
    source
  }

  protected def stateOf(id: DataSourceId): SqlSyncState = await(repo.sqlSyncState(owner1, id)).getOrElse(fail("no state"))

  protected def row(id: Int, extra: String = ""): String = s"""{"id":$id$extra}"""

  protected def batch(rows: Vector[String], fields: Vector[SchemaField] = Vector(SchemaField("id", "integer")),
                      untyped: Set[String] = Set.empty): AppendBatch = {
    val text  = rows.mkString("[", ",", "]")
    val facts = IncrementalFacts(TreeSet.from(untyped), TreeSet.empty[String], TreeSet.empty[String], 100L * rows.size)
    AppendBatch(UUID.randomUUID(), text, rows.size, text.length, Some(fields), Instant.now(), facts)
  }

  protected def number(n: Int): SqlCursorValue = SqlCursorValue.number(new JBigDecimal(n)).get

  /** `last` is the new last value and the rows read that have it. */
  protected def write(read: SqlSyncState, payloads: Vector[AppendBatch], last: Option[(Int, Vector[String])], readAtLast: Boolean = false,
                      more: Boolean = false, older: Option[Boolean] = None): SqlSyncWrite =
    SqlSyncWrite(read, payloads, last.map { case (v, rows) => SqlSyncCursor(number(v), rows.size, SqlRowDigest(rows)) }, readAtLast, more, older,
      Instant.now())

  protected def sync(id: DataSourceId, payloads: Vector[Vector[String]], last: Option[(Int, Vector[String])], readAtLast: Boolean = false,
                     more: Boolean = false, older: Option[Boolean] = None): SqlSyncWriteResult =
    await(repo.writeSqlSync(owner1, id, write(stateOf(id), payloads.map(batch(_)), last, readAtLast, more, older)))

  /** The live rows, oldest first. */
  protected def storedRows(id: DataSourceId): Vector[JsValue] =
    await(repo.readStoredWebhookRows(id)).deliveries.flatMap(d => d.rows.parseJson.asInstanceOf[JsArray].elements.drop(d.skippedRows))

  protected def json(rows: String*): Vector[JsValue] = rows.toVector.map(_.parseJson)

  protected def payloadIds(id: DataSourceId): Vector[String] =
    await(db.run(sql"SELECT id::text FROM webhook_payloads WHERE data_source_id = ${id.value} ORDER BY seq".as[String]))

  /** The stored column list, as name and type. */
  protected def storedColumns(id: DataSourceId): Vector[(String, String)] =
    await(db.run(sql"SELECT inferred_schema::text FROM data_sources WHERE id = ${id.value}".as[String].head))
      .parseJson.asInstanceOf[JsArray].elements.map { column =>
        val fields = column.asJsObject.fields
        (fields("name").asInstanceOf[JsString].value, fields("type").asInstanceOf[JsString].value)
      }

  protected def rawConfig(id: DataSourceId): String =
    await(db.run(sql"SELECT config::text FROM data_sources WHERE id = ${id.value}".as[String].head))

  /** Writes the config past every rule, as a concurrent edit (or an older backend) would have. */
  protected def overwriteConfig(id: DataSourceId, config: SqlSourceConfig): Unit = {
    val encoded = DataSourceConfigCodec.encodeSql(config)
    await(db.run(sqlu"UPDATE data_sources SET config = $encoded::jsonb WHERE id = ${id.value}"))
  }
}
