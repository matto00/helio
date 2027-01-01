package com.helio.infrastructure.persistence.sources

import com.helio.api.protocols.sources.DataSourceConfigCodec
import com.helio.domain.connectors.SqlSyncMessages
import com.helio.domain.engine.{ColumnMerge, SchemaField}
import com.helio.domain.model.{AuthenticatedUser, DataSourceColumns, DataSourceId, SqlSourceConfig, SqlTlsMode}
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import scala.collection.immutable.TreeSet
import scala.concurrent.Future

/** HEL-2279 design D8: the writes of a SQL source's settings and columns that have to see its stored rows. */
private[sources] trait DataSourceSqlSettingsOps { self: DataSourceRepository =>

  import DataSourceRepository._

  /** Writes the config, the name when given, and the clearing, in ONE transaction under the source lock. `expected` is the config
   *  the edit was decided on; a sync in between changes none of it. The stored rows are counted here, so a confirmation is never
   *  asked about a number read earlier. */
  def writeSqlSettings(user: AuthenticatedUser, id: DataSourceId, expected: SqlSourceConfig, change: SqlSettingsChange)
      : Future[SqlSettingsResult] = {
    val target = table.filter(_.id === id.value)
    val next   = change.config
    val config = DataSourceConfigCodec.encodeSql(next)
    val write: DBIO[Int] = change.rename.fold(target.map(r => (r.config, r.updatedAt)).update((config, change.updatedAt)))(name =>
      target.map(r => (r.name, r.config, r.updatedAt)).update((name, config, change.updatedAt)))

    def decided(stored: SqlSourceConfig): DBIO[SqlSettingsResult] = {
      // Another column, or back to `replace`: the rows and the last value mean nothing under the new settings.
      val meaningless = stored.incremental && (!next.incremental || next.cursorColumn != stored.cursorColumn)
      storedRowCount(id).flatMap { rows =>
        if (meaningless && rows > 0 && !change.clearStoredRows) DBIO.successful(SqlSettingsResult.RowsWouldBeRemoved(rows))
        else {
          // A source that becomes incremental starts empty, whatever an older version of the server left behind.
          val clear = meaningless || change.clearStoredRows || (next.incremental && !stored.incremental)
          (if (clear) clearSqlRows(id) else DBIO.successful(())).andThen(write).map(_ => SqlSettingsResult.Written)
        }
      }
    }

    val action: DBIO[SqlSettingsResult] = lockSource(id).andThen(ownedSqlConfig(user.id, id)).flatMap {
      case None => DBIO.successful(SqlSettingsResult.NotFound)
      case Some(stored) if SqlTlsMode.refusedForToken(user, stored, next.tlsMode) =>
        DBIO.successful(SqlSettingsResult.TlsWeakenedByToken)
      case Some(stored) if stored != expected => DBIO.successful(SqlSettingsResult.Moved)
      case Some(stored)                       => decided(stored)
    }
    ctx.withUserContext(user.id.value)(action.transactionally)
  }

  /** The columns of an incremental source after a create or a query edit, from a sample read with `readWith`: nothing is written
   *  when the query, mode or column has changed since. With rows stored they are MERGED into the list (the rows keep their columns,
   *  and `untyped`, the names the sample saw only as null, cannot turn a typed column into text); `Left` when the merge passes a
   *  limit of the store. */
  def saveSqlColumns(user: AuthenticatedUser, id: DataSourceId, readWith: SqlSourceConfig, fields: Vector[SchemaField],
                     untyped: TreeSet[String], at: Instant): Future[Either[String, ColumnsWrite]] = {
    val target = table.filter(_.id === id.value)

    def stored(columns: Vector[SchemaField]): DBIO[Either[String, ColumnsWrite]] =
      target.result.head.map(row => Right(ColumnsWrite.Stored(DataSourceColumns.attach(rowToDomain(row), columns))))

    def merged: DBIO[Either[String, ColumnsWrite]] =
      target.map(_.inferredSchema).result.head.zip(shapeOf(id)).flatMap { case (held, shape) =>
        val columns = ColumnMerge.merge(ColumnMerge.Columns(held, shape.untyped), ColumnMerge.Columns(fields, untyped))
        val next    = shape.copy(untyped = columns.untyped)
        ColumnMerge.violation(columns.fields, next) match {
          case Some(_) => DBIO.successful(Left(SqlSyncMessages.TooManyColumns))
          case None =>
            writeColumns(id, Some(columns.fields), at)
              .andThen(sqlu"UPDATE source_row_state SET shape = ${WebhookShapeCodec.encode(next)}::jsonb WHERE data_source_id = ${id.value}")
              .andThen(stored(columns.fields))
        }
      }

    val action: DBIO[Either[String, ColumnsWrite]] = lockSource(id).andThen(ownedSqlConfig(user.id, id)).flatMap {
      case None => DBIO.successful(Right(ColumnsWrite.NotFound))
      case Some(now) if now.query != readWith.query || now.syncMode != readWith.syncMode || now.cursorColumn != readWith.cursorColumn =>
        target.result.head.map(row => Right(ColumnsWrite.SettingsChanged(rowToDomain(row))))
      case Some(_) =>
        storedRowCount(id).flatMap {
          case 0 => writeColumns(id, Some(fields), at).andThen(stored(fields))
          case _ => merged
        }
    }
    ctx.withUserContext(user.id.value)(action.transactionally)
  }
}
