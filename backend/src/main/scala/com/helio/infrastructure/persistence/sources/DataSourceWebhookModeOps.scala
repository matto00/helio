package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, StoredShape, WebhookSource, WebhookSourceConfig}
import com.helio.api.protocols.sources.WebhookConfigCodec
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.collection.immutable.TreeSet
import scala.concurrent.Future

/** HEL-606, HEL-609 D7: what a settings edit decided its pricing and hashing on; the write refuses if any of it has moved. */
final case class WebhookSettingsMarker(config: String, hasState: Boolean, newestPayload: Option[UUID])

/** The stored delivery of a `replace` source that has no price yet, with the source's column list. */
final case class UnpricedDelivery(payloadId: UUID, rows: String, columns: Vector[SchemaField])

final case class PricedDelivery(payloadId: UUID, shape: StoredShape, heapBytes: Long)

/** HEL-609: a stored payload to be hashed, without its text. */
final case class HashablePayload(seq: Long, rowCount: Int, skippedRows: Int, byteCount: Int, heapBytes: Option[Long])

/** What a settings edit does to the stored key hashes: nothing, remove them, or write new ones (which starts the row counts again). The
 *  list of key columns that have had a value (HEL-2320) goes and starts with them. */
sealed trait KeyHashWrite
object KeyHashWrite {
  case object Keep extends KeyHashWrite
  case object Clear extends KeyHashWrite
  final case class Replace(bySeq: Vector[(Long, Array[Byte])], rowsWithoutKey: Long, columnsWithValue: TreeSet[String]) extends KeyHashWrite
}

/** What it does to the remembered delivery ids: nothing, forget them, or start from none. */
sealed trait DeliveryIdWrite
object DeliveryIdWrite {
  case object Keep extends DeliveryIdWrite
  case object Forget extends DeliveryIdWrite
  final case class Restart(at: Instant) extends DeliveryIdWrite
}

final case class WebhookSettingsChange(config: WebhookSourceConfig, rename: Option[String], priced: Option[PricedDelivery],
                                       hashes: KeyHashWrite, ids: DeliveryIdWrite, updatedAt: Instant)

/** HEL-606 design D1, D7: creating a source in `incremental` mode and changing a source's mode and settings. */
private[sources] trait DataSourceWebhookModeOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceRowAppendOps.{setBytes => _, setBytesOption => _}

  private implicit val marker: GetResult[WebhookSettingsMarker] = GetResult(r =>
    WebhookSettingsMarker(r.nextString(), r.nextBoolean(), r.nextStringOption().map(UUID.fromString)))

  private def markerOf(id: DataSourceId): DBIO[Option[WebhookSettingsMarker]] =
    sql"""SELECT ds.config::text,
                 EXISTS (SELECT 1 FROM source_row_state s WHERE s.data_source_id = ds.id),
                 (SELECT p.id::text FROM webhook_payloads p WHERE p.data_source_id = ds.id ORDER BY p.seq DESC LIMIT 1)
          FROM data_sources ds WHERE ds.id = ${id.value}""".as[WebhookSettingsMarker].headOption

  private def emptyState(id: DataSourceId): DBIO[Int] = {
    val shape = WebhookShapeCodec.encode(StoredShape())
    sqlu"INSERT INTO source_row_state (data_source_id, shape) VALUES (${id.value}, $shape::jsonb) ON CONFLICT (data_source_id) DO NOTHING"
  }

  /** A source in `incremental` mode has its state from the start. */
  def insertIncrementalWebhook(source: WebhookSource, user: AuthenticatedUser): Future[WebhookSource] = {
    val since = Option.when(source.config.skipRepeatedDeliveries)(Timestamp.from(source.createdAt))
    ctx.withUserContext(user.id.value)(
      (table += domainToRow(source))
        .andThen(emptyState(source.id))
        .andThen(sqlu"UPDATE source_row_state SET repeats_known_since = $since WHERE data_source_id = ${source.id.value}")
        .transactionally
    ).map(_ => source)
  }

  def webhookSettingsMarker(user: AuthenticatedUser, id: DataSourceId): Future[Option[WebhookSettingsMarker]] =
    ctx.withUserContext(user.id.value)(markerOf(id))

  def unpricedWebhookDelivery(user: AuthenticatedUser, id: DataSourceId, payloadId: UUID): Future[Option[UnpricedDelivery]] =
    ctx.withUserContext(user.id.value)(
      sql"SELECT rows FROM webhook_payloads WHERE id = ${payloadId.toString}::uuid AND data_source_id = ${id.value}".as[String].headOption
        .zip(table.filter(_.id === id.value).map(_.inferredSchema).result.headOption)
    ).map { case (rows, columns) => rows.map(UnpricedDelivery(payloadId, _, columns.getOrElse(Vector.empty))) }

  def webhookStoredShape(user: AuthenticatedUser, id: DataSourceId): Future[StoredShape] =
    ctx.withUserContext(user.id.value)(shapeOf(id))

  def webhookHashablePayloads(user: AuthenticatedUser, id: DataSourceId): Future[Vector[HashablePayload]] = {
    implicit val read: GetResult[HashablePayload] =
      GetResult(r => HashablePayload(r.nextLong(), r.nextInt(), r.nextInt(), r.nextInt(), r.nextLongOption()))
    ctx.withUserContext(user.id.value)(
      sql"""SELECT seq, row_count, skipped_rows, byte_count, heap_bytes FROM webhook_payloads
            WHERE data_source_id = ${id.value} ORDER BY seq""".as[HashablePayload])
  }

  def webhookPayloadTexts(user: AuthenticatedUser, id: DataSourceId, seqs: Vector[Long]): Future[Vector[(Long, String)]] = {
    implicit val read: GetResult[(Long, String)] = GetResult(r => (r.nextLong(), r.nextString()))
    ctx.withUserContext(user.id.value)(
      sql"""SELECT seq, rows FROM webhook_payloads WHERE data_source_id = ${id.value} AND seq IN (#${seqs.mkString(",")})
            ORDER BY seq""".as[(Long, String)])
  }

  /** Writes the config, the name when the change holds one, and what follows from the new settings, in ONE transaction under the source
   *  lock. `false`, with nothing written, when the source no longer looks as `expected`. */
  def writeWebhookSettings(user: AuthenticatedUser, id: DataSourceId, expected: WebhookSettingsMarker, change: WebhookSettingsChange)
      : Future[Boolean] = {
    val config = WebhookConfigCodec.encode(change.config)
    val target = table.filter(_.id === id.value)
    val write: DBIO[Unit] = for {
      // A name read before the edit is never written back: a rename committed since then stands.
      _ <- change.rename.fold(target.map(r => (r.config, r.updatedAt)).update((config, change.updatedAt)))(name =>
             target.map(r => (r.name, r.config, r.updatedAt)).update((name, config, change.updatedAt)))
      _ <- change.priced.fold[DBIO[Int]](
             if (change.config.incremental) emptyState(id) else DBIO.successful(0)
           ) { p =>
             val shape = WebhookShapeCodec.encode(p.shape)
             sqlu"UPDATE webhook_payloads SET heap_bytes = ${p.heapBytes} WHERE id = ${p.payloadId.toString}::uuid".andThen(
               sqlu"""INSERT INTO source_row_state (data_source_id, shape) VALUES (${id.value}, $shape::jsonb)
                      ON CONFLICT (data_source_id) DO UPDATE SET shape = EXCLUDED.shape""")
           }
      _ <- writeHashes(id, change.hashes)
      _ <- writeIds(id, change.ids)
    } yield ()
    ctx.withUserContext(user.id.value)(
      lockSource(id).andThen(markerOf(id)).flatMap { now =>
        if (now.contains(expected)) write.map(_ => true) else DBIO.successful(false)
      }.transactionally
    )
  }

  private def writeHashes(id: DataSourceId, hashes: KeyHashWrite): DBIO[Unit] = hashes match {
    case KeyHashWrite.Keep  => DBIO.successful(())
    case KeyHashWrite.Clear =>
      sqlu"UPDATE webhook_payloads SET row_keys = NULL WHERE data_source_id = ${id.value}".andThen(
        sqlu"""UPDATE source_row_state SET shape = shape - ${WebhookShapeCodec.KeyColumnsWithValue}::text
               WHERE data_source_id = ${id.value}""").map(_ => ())
    case KeyHashWrite.Replace(bySeq, withoutKey, columnsWithValue) =>
      val written = bySeq.grouped(500).foldLeft[DBIO[Unit]](DBIO.successful(())) { (done, batch) =>
        done.andThen(SimpleDBIO[Unit] { context =>
          val values    = Vector.fill(batch.size)("(?::bigint, ?::bytea)").mkString(",")
          val statement = context.connection.prepareStatement(
            s"""UPDATE webhook_payloads p SET row_keys = v.row_keys FROM (VALUES $values) AS v(seq, row_keys)
                WHERE p.data_source_id = ? AND p.seq = v.seq""")
          try {
            batch.zipWithIndex.foreach { case ((seq, keys), i) =>
              statement.setLong(2 * i + 1, seq)
              statement.setBytes(2 * i + 2, keys)
            }
            statement.setString(2 * batch.size + 1, id.value)
            statement.executeUpdate()
            ()
          } finally statement.close()
        })
      }
      val seen = WebhookShapeCodec.encodeNames(columnsWithValue).compactPrint
      written.andThen(
        sqlu"""UPDATE source_row_state SET left_out_rows = 0, replaced_rows = 0, rows_without_key = $withoutKey,
                 shape = jsonb_set(shape, ARRAY[${WebhookShapeCodec.KeyColumnsWithValue}::text], $seen::jsonb)
               WHERE data_source_id = ${id.value}""").map(_ => ())
  }

  private def writeIds(id: DataSourceId, ids: DeliveryIdWrite): DBIO[Unit] = {
    def forget = sqlu"DELETE FROM source_delivery_ids WHERE data_source_id = ${id.value}"
    ids match {
      case DeliveryIdWrite.Keep => DBIO.successful(())
      case DeliveryIdWrite.Forget =>
        forget.andThen(sqlu"UPDATE source_row_state SET repeats_known_since = NULL WHERE data_source_id = ${id.value}").map(_ => ())
      case DeliveryIdWrite.Restart(at) =>
        val since = Timestamp.from(at)
        forget.andThen(
          sqlu"""UPDATE source_row_state SET repeated_deliveries = 0, deliveries_without_id = 0, repeats_known_since = $since
                 WHERE data_source_id = ${id.value}""").map(_ => ())
    }
  }
}
