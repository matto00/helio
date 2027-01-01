package com.helio.services.sources

import com.helio.domain.connectors._
import com.helio.domain.engine.{SourceReadLimitException, SourceReadLimits}
import com.helio.domain.model.{SqlSource, SqlSourceConfig, StorableJson}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SqlRowDigest, SqlSyncCursor, SqlSyncState, SqlSyncWrite, SqlSyncWriteResult}
import spray.json.JsObject

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-2279 D3: one sync of an incremental SQL source: read the state, read the database, and write rows and cursor together as the
 *  source's owner, or nothing. Only a real run and a refresh call it (D2). It fails with a [[SourceReadLimitException]], whose text a
 *  run shows, for a refusal, and as any SQL read does otherwise. */
final class SqlSyncService(
    repo: DataSourceRepository,
    resolveHost: String => Try[Array[InetAddress]],
    isBlocked: (String, InetAddress) => Boolean,
    registry: SqlPoolRegistry = SqlPoolRegistry.default,
    caps: SqlReadCaps = SqlReadCaps.engine,
    // Test seam: runs between a sync's read and its write; production never passes it.
    beforeWrite: () => Future[Unit] = () => Future.unit
)(implicit ec: ExecutionContext) {

  /** `claim` is where the read's share of the rows pool comes from, and how long it may wait for it. It is held until the write
   *  ends. */
  def sync(source: SqlSource, claim: SqlRowsClaim = SqlRowsClaim.default): Future[Unit] = attempt(source, claim, None)

  /** `lost` is the config of a first try that another write overtook. */
  private def attempt(source: SqlSource, claim: SqlRowsClaim, lost: Option[SqlSourceConfig]): Future[Unit] =
    repo.sqlSyncState(source.ownerId, source.id).flatMap {
      case Some(state) if state.config.incremental && lost.forall(sameSettings(_, state.config)) =>
        once(source.copy(config = state.config), state, claim).flatMap {
          case SqlSyncWriteResult.Written                     => Future.unit
          case SqlSyncWriteResult.Overtaken if lost.isEmpty   => attempt(source, claim, Some(state.config))
          case SqlSyncWriteResult.Overtaken                   => useTheStore(source, state.config)
          case SqlSyncWriteResult.Changed                     => refused(source, ColumnReadAnswer.ChangedWhileRead)
          case SqlSyncWriteResult.Refused(message)            => refused(source, message)
        }
      case _ => refused(source, ColumnReadAnswer.ChangedWhileRead)
    }

  private def sameSettings(a: SqlSourceConfig, b: SqlSourceConfig): Boolean =
    a.incremental == b.incremental && a.query == b.query && a.cursorColumn == b.cursorColumn

  /** After a second loss: what won read its cursor after the first winner's commit, so after this sync began, and its rows are at
   *  least as fresh. An emptied store is no result. */
  private def useTheStore(source: SqlSource, read: SqlSourceConfig): Future[Unit] =
    repo.sqlSyncState(source.ownerId, source.id).flatMap {
      case Some(state) if sameSettings(read, state.config) && state.lastSyncedAt.isDefined => Future.unit
      case _ => refused(source, ColumnReadAnswer.ChangedWhileRead)
    }

  private def shown(source: SqlSource, message: String, busy: Boolean = false): SourceReadLimitException =
    new SourceReadLimitException(s"""Source "${source.name}": $message""", busy)

  private def refused[T](source: SqlSource, message: String): Future[T] = Future.failed(shown(source, message))

  private def once(source: SqlSource, state: SqlSyncState, claim: SqlRowsClaim): Future[SqlSyncWriteResult] = {
    val config = source.config
    SqlQueryGate.refusal(config) match {
      case Some(refusal) => Future.failed(new IllegalArgumentException(SqlSyncRead.failureMessage(refusal)))
      case None =>
        SourceReadLimits.rowCap(source) match {
          case Left(message) => refused(source, message)
          case Right(rowCap) =>
            val n    = math.min(rowCap, repo.storedRowLimit)
            val hold = new RowsHold(claim.pool, claim.budget())
            // The claim holds the write's own bytes from the start, so that no write has to ask for more than the read gave back.
            val want = SourceReadLimits.sqlClaimBytes(n + 2, math.max(caps.driverReserve(config.dialect), caps.syncWriteBytes), caps.budgetBytes)
            hold.claimAndOpen(want).flatMap {
              case None => Future.failed(shown(source, SourceReadLimits.SourceRowsBusyMessage, busy = true))
              case Some(account) =>
                Future(blocking(SqlSyncRead(source, state.cursor, n + 2, resolveHost, isBlocked, registry, caps, account)))
                  .recoverWith { case NonFatal(failure) => Future.failed(readFailure(source, failure)) }
                  // Charged before anything of the write is built, so a write cannot fail halfway for memory.
                  .flatMap { read =>
                    if (account.charge(caps.syncWriteBytes)) write(source, state, n, read)
                    else Future.failed(shown(source, SourceReadLimits.SourceRowsBusyMessage, busy = true))
                  }
                  .transform { outcome => account.settle(); outcome }
            }.transform { outcome => hold.close(); outcome }
        }
    }
  }

  private def readFailure(source: SqlSource, failure: Throwable): Throwable = failure match {
    case SqlSyncRefusal(message)        => shown(source, message)
    case SqlReadLimitException(message) => shown(source, message)
    case _: SqlTlsRefusedException      => shown(source, SqlTls.RefusedMessage)
    case SqlRowsBusyException(message)  => shown(source, message, busy = true)
    case other                          => new IllegalArgumentException(SqlSyncRead.failureMessage(other))
  }

  private def write(source: SqlSource, state: SqlSyncState, n: Int, read: SqlSyncRead.Result): Future[SqlSyncWriteResult] = {
    val first = state.cursor.isEmpty
    val kept  = if (first) SqlSyncSelection.first(read.values, n) else SqlSyncSelection.later(read.values, n)
    kept match {
      case None =>
        refused(source, SqlSyncMessages.tooManyOneValue(source.config.cursorColumn.getOrElse(""), n, atLimit = n >= repo.storedRowLimit))
      case Some(range) =>
        val objects = read.rows.slice(range.from, range.until).map(JsObject(_))
        val values  = read.values.slice(range.from, range.until)
        if (objects.exists(StorableJson.problem(_, _ => true).isDefined)) refused(source, SqlSyncMessages.Unstorable)
        else {
          val now   = Instant.now()
          val texts = objects.map(_.compactPrint)
          val cursor = values.lastOption.map { last =>
            val atLast = texts.zip(values).collect { case (text, value) if value == last => text }
            SqlSyncCursor(last, atLast.size, SqlRowDigest(atLast))
          }
          val changes = SqlSyncWrite(state, SqlSyncPayloads(objects.zip(texts), n, now), cursor,
            readAtLast = state.cursor.exists(values.contains), moreRowsWaiting = range.moreWaiting,
            olderRowsUnread = Option.when(first)(range.olderUnread), syncedAt = now)
          beforeWrite().flatMap(_ => repo.writeSqlSync(source.ownerId, source.id, changes))
        }
    }
  }
}
