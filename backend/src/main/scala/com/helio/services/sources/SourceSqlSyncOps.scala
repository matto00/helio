package com.helio.services.sources

import com.helio.api.protocols.sources.SqlSyncStateResponse
import com.helio.domain.connectors.{SchemaUnit, SqlSyncMessages}
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, SqlSource, WebhookSyncMode}
import com.helio.services.ServiceError

import java.time.Instant
import scala.concurrent.Future

/** HEL-2279: what an incremental SQL source adds to [[SourceService]]: the check and columns of a create, its state and "start over".
 *  State and start over are the owner's alone; everyone else gets the `404` of a source that is not there. */
private[sources] trait SourceSqlSyncOps { self: SourceService =>

  private def noSource: ServiceError = ServiceError.NotFound("Data source not found")

  /** The create of an `incremental` source: a column the database shows to be unusable saves nothing; `inserted` otherwise. */
  private[sources] def createIncrementalSql(source: SqlSource, now: Instant, user: AuthenticatedUser, unit: SchemaUnit)(
      inserted: (SqlSource => Future[CreateSourceEnvelope.Created]) => Future[Either[ServiceError, CreateSourceEnvelope.Created]]
  ): Future[Either[ServiceError, CreateSourceEnvelope.Created]] = {
    val claim = unit.sqlRowsClaimOr(sqlRowsClaim)
    SqlSyncProbe(source.config, None, sqlResolveHost, sqlIsBlocked, claim).flatMap {
      case SqlSyncProbe.Refused(message) => Future.successful(Left(ServiceError.BadRequest(message)))
      case answer =>
        val unreadable = Some(answer).collect { case SqlSyncProbe.Unreadable(message) => message }
        inserted(saved => CreateSourceEnvelope.buildSqlIncremental(source.config, saved, now, dataSourceRepo, user, sqlResolveHost,
          sqlIsBlocked, claim, unreadable))
    }
  }

  def sqlSyncState(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, SqlSyncStateResponse]] =
    dataSourceRepo.sqlSyncState(user.id, id).map(_.toRight(noSource).map { state =>
      SqlSyncStateResponse(
        syncMode = state.config.syncMode.getOrElse(WebhookSyncMode.Replace),
        cursorColumn = state.config.cursorColumn,
        storedRows = state.storedRows,
        droppedRows = state.droppedRows,
        lastDroppedAt = state.lastDroppedAt.map(_.toString),
        lastValue = state.cursor.map(_.text),
        lastSyncedAt = state.lastSyncedAt.map(_.toString),
        moreRowsWaiting = state.moreRowsWaiting,
        olderRowsUnread = state.olderRowsUnread)
    })

  def startSqlSourceOver(id: DataSourceId, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    dataSourceRepo.startSqlSourceOver(user, id).map {
      case None => Left(noSource)
      case Some(_) =>
        audit(Some(id.value), user, "data_source.rows.clear")
        Right(())
    }
}
