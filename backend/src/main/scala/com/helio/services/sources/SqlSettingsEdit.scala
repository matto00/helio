package com.helio.services.sources

import com.helio.domain.connectors.{SqlRowsClaim, SqlSyncMessages}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SqlSettingsChange, SqlSettingsResult}
import com.helio.services.ServiceError

import java.net.InetAddress
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-2279 D8: an edit of a SQL source's query, sync mode or cursor column, which decides about stored rows: the token rule on the
 *  source as read, then the check against the database for an `incremental` result, then one write under the source lock. */
private[sources] final class SqlSettingsEdit(
    repo: DataSourceRepository,
    resolveHost: String => Try[Array[InetAddress]],
    isBlocked: (String, InetAddress) => Boolean
)(implicit ec: ExecutionContext) {
  import SqlSettingsEdit._

  /** `Right` once saved: the source as stored, and what the check could not read. */
  def write(request: Request, next: SqlSource, user: AuthenticatedUser, claim: SqlRowsClaim)
      : Future[Either[ServiceError, (DataSource, Option[String])]] = {
    val stored = request.stored.config
    if (SqlTlsMode.refusedForToken(user, stored, next.config.tlsMode))
      Future.successful(Left(ServiceError.Forbidden(SourceConfigEditService.TokenCannotTurnOffTlsMessage)))
    else
      check(request, next.config, user, claim).flatMap {
        case SqlSyncProbe.Refused(message) => Future.successful(Left(ServiceError.BadRequest(message)))
        case answer =>
          val unreadable = Some(answer).collect { case SqlSyncProbe.Unreadable(message) => message }
          val change     = SqlSettingsChange(next.config, request.rename, request.clearStoredRows, next.updatedAt)
          repo.writeSqlSettings(user, request.stored.id, stored, change).flatMap {
            case SqlSettingsResult.Written =>
              repo.findByIdOwned(request.stored.id, user).map {
                case Some(saved) => Right(saved -> unreadable)
                case None        => Left(ServiceError.NotFound("Data source not found"))
              }
            case SqlSettingsResult.NotFound => Future.successful(Left(ServiceError.NotFound("Data source not found")))
            // The source as read passed the token rule, so only an edit in between can refuse it here.
            case SqlSettingsResult.TlsWeakenedByToken | SqlSettingsResult.Moved =>
              Future.successful(Left(ServiceError.Conflict(SourceConfigEditService.SourceChangedMessage)))
            case SqlSettingsResult.RowsWouldBeRemoved(rows) =>
              Future.successful(Left(ServiceError.Conflict(SqlSyncMessages.rowsWouldBeRemoved(rows))))
          }
      }
  }

  /** Rows that are kept have a last value, whose kind the new query's column must still have. */
  private def check(request: Request, next: SqlSourceConfig, user: AuthenticatedUser, claim: SqlRowsClaim)
      : Future[SqlSyncProbe.Answer] = {
    val stored = request.stored.config
    if (!next.incremental || !changes(stored, next)) Future.successful(SqlSyncProbe.Passed)
    else {
      val keeps = stored.incremental && stored.cursorColumn == next.cursorColumn && !request.clearStoredRows
      val last =
        if (keeps) repo.sqlSyncState(user.id, request.stored.id).map(_.flatMap(_.cursor))
        else Future.successful(None)
      last.flatMap(SqlSyncProbe(next, _, resolveHost, isBlocked, claim))
    }
  }
}

private[sources] object SqlSettingsEdit {

  /** The source the edit was decided on, the new name when one came with it, and `clearStoredRows`. */
  final case class Request(stored: SqlSource, rename: Option[String], clearStoredRows: Boolean)

  /** A change of the query, the column or the mode: what `clearStoredRows` goes with, and what the database is asked about. */
  def changes(stored: SqlSourceConfig, next: SqlSourceConfig): Boolean =
    next.query != stored.query || movesSync(stored, next)

  private def movesSync(stored: SqlSourceConfig, next: SqlSourceConfig): Boolean =
    next.syncMode != stored.syncMode || next.cursorColumn != stored.cursorColumn

  /** Whether the edit goes the way that decides about stored rows: `DataSourceRepository.update` never changes the mode or the
   *  column, nor the query of an `incremental` source. */
  def decidesRows(stored: SqlSourceConfig, next: SqlSourceConfig, clearStoredRows: Boolean): Boolean =
    clearStoredRows || movesSync(stored, next) || (next.query != stored.query && stored.incremental)
}
