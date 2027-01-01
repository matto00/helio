package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.DataSourceConfigCodec
import com.helio.domain.connectors.{SqlCursorClass, SqlCursorValue, SqlSyncMessages}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, SqlSourceConfig, StoredDelivery, StoredShape, StoredWebhookRows, UserId}
import slick.jdbc.GetResult
import slick.jdbc.PostgresProfile.api._

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.sql.Timestamp
import java.util.{Arrays, UUID}
import scala.concurrent.Future
import scala.util.control.NoStackTrace

/** HEL-2279: the store side of an incremental SQL source's sync (design D3, D6, D8). Rows go through
 *  [[DataSourceRowAppendOps.appendRows]]; the cursor and the sync's number are in `source_row_state`. Every entry point is the
 *  source owner's, and names the owner in its query as well as in the RLS context. */
private[sources] trait DataSourceSqlSyncOps { self: DataSourceRepository =>

  import DataSourceRepository._
  import DataSourceRowAppendOps.setBytes
  import DataSourceSqlSyncOps.Undo

  private type StateColumns = (Long, Option[SqlCursorValue], Int, Option[Array[Byte]], Option[Timestamp], Boolean, Boolean, Long, Option[Timestamp])

  private implicit val stateColumns: GetResult[StateColumns] = GetResult { r =>
    val version     = r.nextLong()
    val cursorClass = r.nextStringOption().flatMap(SqlCursorClass.parse)
    val cursorText  = r.nextStringOption()
    val cursor      = cursorClass.zip(cursorText).flatMap { case (c, text) => SqlCursorValue.parse(c, text) }
    (version, cursor, r.nextInt(), r.nextBytesOption(), r.nextTimestampOption(), r.nextBoolean(), r.nextBoolean(), r.nextLong(),
      r.nextTimestampOption())
  }

  private[sources] def ownedSqlConfig(owner: UserId, id: DataSourceId): DBIO[Option[SqlSourceConfig]] =
    table.filter(r => r.id === id.value && r.ownerId === UUID.fromString(owner.value) && r.sourceType === DataSourceKind.Sql)
      .map(_.config).result.headOption.map(_.map(DataSourceConfigCodec.decodeSql))

  private[sources] def storedRowCount(id: DataSourceId): DBIO[Long] =
    sql"SELECT COALESCE(SUM(row_count - skipped_rows), 0)::bigint FROM webhook_payloads WHERE data_source_id = ${id.value}"
      .as[Long].head

  private def stateColumnsOf(id: DataSourceId): DBIO[Option[StateColumns]] =
    sql"""SELECT sync_version, cursor_class, cursor_value, cursor_rows, cursor_digest, last_synced_at, more_rows_waiting,
                 older_rows_unread, dropped_rows, last_dropped_at
          FROM source_row_state WHERE data_source_id = ${id.value}""".as[StateColumns].headOption

  /** The most rows the store keeps of one source: a sync never reads more. */
  def storedRowLimit: Int = storedRowsCap.maxRows

  /** `None`: no SQL source of this owner. Read without a lock: a write that lands in between raises the number. */
  def sqlSyncState(owner: UserId, id: DataSourceId): Future[Option[SqlSyncState]] = {
    val action: DBIO[Option[SqlSyncState]] = ownedSqlConfig(owner, id).flatMap {
      case None => DBIO.successful(None)
      case Some(config) =>
        stateColumnsOf(id).zip(storedRowCount(id)).map { case (state, rows) =>
          Some(state.fold(SqlSyncState(config, storedRows = rows)) {
            case (version, cursor, cursorRows, digest, syncedAt, waiting, unread, dropped, droppedAt) =>
              SqlSyncState(config, version, cursor, cursorRows, digest, syncedAt.map(_.toInstant), waiting, unread, rows, dropped,
                droppedAt.map(_.toInstant))
          })
        }
    }
    ctx.withUserContext(owner.value)(action.transactionally)
  }

  private implicit val storedRow: GetResult[(Option[StoredDelivery], Option[String], Option[Long], Option[Boolean])] = GetResult { r =>
    val rows     = r.nextStringOption()
    val skipped  = r.nextIntOption()
    val bytes    = r.nextIntOption()
    val price    = r.nextLongOption()
    val delivery = rows.map(StoredDelivery(_, skipped.getOrElse(0), bytes.getOrElse(0), price))
    (delivery, r.nextStringOption(), r.nextLongOption(), r.nextBooleanOption())
  }

  /** The rows of an incremental SQL source that has synced, oldest first; `None` for any other, whose database is read instead.
   *  ONE statement, so a sync or a clearing in the same moment is seen whole or not at all. `newest` reads only the latest payloads
   *  that hold that many rows. Privileged callsite, as [[DataSourceWebhookStoreOps.readStoredWebhookRows]]: the caller is
   *  authorized for the pipeline or the source already. */
  def readSyncedSqlRows(id: DataSourceId, newest: Option[Int] = None): Future[Option[StoredWebhookRows]] = {
    val wanted = newest.fold(Long.MaxValue)(_.toLong)
    ctx.withSystemContext(
      sql"""SELECT p.rows, p.skipped_rows, p.byte_count, p.heap_bytes,
                   CASE WHEN row_number() OVER w = 1 THEN s.shape::text END,
                   CASE WHEN row_number() OVER w = 1 THEN s.dropped_rows END,
                   CASE WHEN row_number() OVER w = 1 THEN s.more_rows_waiting END
            FROM source_row_state s
            JOIN data_sources ds ON ds.id = s.data_source_id AND ds.source_type = ${DataSourceKind.Sql}
                 AND ds.config::jsonb ->> 'syncMode' = 'incremental'
            LEFT JOIN (SELECT *, SUM(row_count - skipped_rows) OVER (ORDER BY seq DESC) - (row_count - skipped_rows) AS newer
                       FROM webhook_payloads WHERE data_source_id = ${id.value}) p ON p.newer < $wanted
            WHERE s.data_source_id = ${id.value} AND s.last_synced_at IS NOT NULL
            WINDOW w AS (ORDER BY p.seq)
            ORDER BY p.seq""".as[(Option[StoredDelivery], Option[String], Option[Long], Option[Boolean])]
    ).map { found =>
      found.headOption.map { case (_, shape, dropped, waiting) =>
        StoredWebhookRows(found.flatMap(_._1), shape.map(WebhookShapeCodec.decode), dropped.getOrElse(0L), incremental = true,
          rowCap = storedRowsCap.maxRows, moreRowsWaiting = waiting.contains(true))
      }
    }
  }

  /** D3.4: everything a sync saves, in ONE transaction under the source lock, or nothing. */
  def writeSqlSync(owner: UserId, id: DataSourceId, write: SqlSyncWrite): Future[SqlSyncWriteResult] = {
    val read = write.read.config
    val action: DBIO[SqlSyncWriteResult] = lockSource(id).andThen(ownedSqlConfig(owner, id)).flatMap {
      case Some(now) if now.incremental && now.query == read.query && now.cursorColumn == read.cursorColumn =>
        stateColumnsOf(id).flatMap { state =>
          if (state.fold(0L)(_._1) != write.read.syncVersion) DBIO.successful(SqlSyncWriteResult.Overtaken)
          else applySync(id, write).map(_ => SqlSyncWriteResult.Written)
        }
      case _ => DBIO.successful(SqlSyncWriteResult.Changed)
    }
    ctx.withUserContext(owner.value)(action.transactionally).recover { case Undo(message) => SqlSyncWriteResult.Refused(message) }
  }

  private def applySync(id: DataSourceId, write: SqlSyncWrite): DBIO[Unit] = {
    val read = write.read
    // D6: the rows read are exactly the stored ones at the last value.
    val unchanged = write.cursor.exists(c => read.cursor.contains(c.value) && read.cursorDigest.exists(Arrays.equals(_, c.digest)))
    // D6: rows were read at the last value, so the stored rows of that value (always the newest live ones) make way for them.
    // When NONE was read at it (all deleted at the source, a purge) the stored rows stay (owner, 2026-12-31): a row deleted in the
    // database stays in Helio, as the form says, and removing them here would lose rows nothing can bring back.
    val takeOut = if (write.readAtLast) read.cursorRows else 0
    val rows: DBIO[Unit] =
      if (unchanged) DBIO.successful(())
      else
        write.payloads.zipWithIndex.foldLeft[DBIO[Unit]](DBIO.successful(())) { case (done, (batch, index)) =>
          // A pulled row arms no auto-run.
          done.andThen(appendRows(id, batch.copy(runArmed = true), AppendPolicy(), if (index == 0) takeOut else 0)).flatMap {
            case AppendOutcome.Refused(_) => DBIO.failed(Undo(SqlSyncMessages.TooManyColumns))
            case _                        => DBIO.successful(())
          }
        }
    rows.andThen(writeSyncState(id, write, unchanged))
  }

  private def writeSyncState(id: DataSourceId, write: SqlSyncWrite, unchanged: Boolean): DBIO[Unit] = {
    val at = Timestamp.from(write.syncedAt)
    val always = emptyStateRow(id).andThen(
      sqlu"""UPDATE source_row_state SET sync_version = sync_version + 1, last_synced_at = $at,
               more_rows_waiting = ${write.moreRowsWaiting}, older_rows_unread = COALESCE(${write.olderRowsUnread}, older_rows_unread)
             WHERE data_source_id = ${id.value}""")
    val cursor = write.cursor.filterNot(_ => unchanged).fold[DBIO[Int]](DBIO.successful(0)) { c =>
      // After the trim: never more rows at the last value than are stored.
      sqlu"""UPDATE source_row_state SET cursor_class = ${c.value.cursorClass.wire}, cursor_value = ${c.value.text},
               cursor_digest = ${c.digest},
               cursor_rows = LEAST(${c.rows.toLong}, (SELECT COALESCE(SUM(row_count - skipped_rows), 0) FROM webhook_payloads
                                                    WHERE data_source_id = ${id.value}))::int
             WHERE data_source_id = ${id.value}"""
    }
    always.andThen(cursor).map(_ => ())
  }

  private def emptyStateRow(id: DataSourceId): DBIO[Int] = {
    val shape = WebhookShapeCodec.encode(StoredShape())
    sqlu"INSERT INTO source_row_state (data_source_id, shape) VALUES (${id.value}, $shape::jsonb) ON CONFLICT (data_source_id) DO NOTHING"
  }

  /** D8: removes the stored rows and EMPTIES the state row, keeping it and raising `sync_version`: a number never comes back, so a
   *  sync that read before this is never written. Every column of `source_row_state` is named. The caller holds the source lock. */
  private[sources] def clearSqlRows(id: DataSourceId): DBIO[Unit] =
    sqlu"DELETE FROM webhook_payloads WHERE data_source_id = ${id.value}"
      .andThen(emptyStateRow(id))
      .andThen(
        sqlu"""UPDATE source_row_state SET shape = ${WebhookShapeCodec.encode(StoredShape())}::jsonb, dropped_rows = 0,
                 last_dropped_at = NULL, left_out_rows = 0, replaced_rows = 0, rows_without_key = 0, repeated_deliveries = 0,
                 deliveries_without_id = 0, repeats_known_since = NULL, last_unchanged_at = NULL, cursor_class = NULL,
                 cursor_value = NULL, cursor_rows = 0, cursor_digest = NULL, sync_version = sync_version + 1,
                 last_synced_at = NULL, more_rows_waiting = false, older_rows_unread = false
               WHERE data_source_id = ${id.value}""")
      .map(_ => ())

  /** "Start over": the number of rows removed, or `None` when the caller owns no such SQL source. */
  def startSqlSourceOver(user: AuthenticatedUser, id: DataSourceId): Future[Option[Long]] = {
    val action: DBIO[Option[Long]] = lockSource(id).andThen(ownedSqlConfig(user.id, id)).flatMap {
      case None    => DBIO.successful(None)
      case Some(_) => storedRowCount(id).flatMap(rows => clearSqlRows(id).map(_ => Some(rows)))
    }
    ctx.withUserContext(user.id.value)(action.transactionally)
  }
}

private[sources] object DataSourceSqlSyncOps {

  /** Rolls a sync's transaction back with the reason it stores nothing. */
  private final case class Undo(message: String) extends RuntimeException with NoStackTrace
}

/** HEL-2279 D3, D6: the hash that says whether the rows read at the last value are the ones already stored: over the sorted
 *  hashes of the rows, so the database's order among equal values does not matter. */
object SqlRowDigest {
  def apply(rows: Seq[String]): Array[Byte] = {
    def sha(): MessageDigest = MessageDigest.getInstance("SHA-256")
    val hashes               = rows.map(row => sha().digest(row.getBytes(UTF_8))).sortWith(Arrays.compare(_, _) < 0)
    val whole                = sha()
    hashes.foreach(whole.update)
    whole.digest()
  }
}
