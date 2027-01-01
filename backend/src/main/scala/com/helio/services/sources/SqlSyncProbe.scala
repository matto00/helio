package com.helio.services.sources

import com.helio.domain.connectors._
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig

import java.net.InetAddress
import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.Try
import scala.util.control.NonFatal

/** HEL-2279 D8: what saving an `incremental` source asks its database: the columns, the cursor column's type and that it is empty
 *  nowhere. A refusal of the column stops the save; any other failure is saved and reported as `fetchError`. */
private[sources] object SqlSyncProbe {

  sealed trait Answer
  case object Passed                          extends Answer
  final case class Refused(message: String)   extends Answer
  final case class Unreadable(message: String) extends Answer

  def apply(config: SqlSourceConfig, last: Option[SqlCursorValue], resolveHost: String => Try[Array[InetAddress]],
            isBlocked: (String, InetAddress) => Boolean, claim: SqlRowsClaim)(implicit ec: ExecutionContext): Future[Answer] = {
    val caps = SqlReadCaps.default
    SqlQueryGate.refusal(config) match {
      case Some(refusal) => Future.successful(Unreadable(SqlSyncRead.failureMessage(refusal)))
      case None =>
        val hold = new RowsHold(claim.pool, claim.budget())
        val want = SourceReadLimits.sqlClaimBytes(1, caps.driverReserve(config.dialect), caps.budgetBytes)
        hold.claimAndOpen(want).flatMap {
          case None => Future.successful(Unreadable(SourceReadLimits.SourceRowsBusyMessage))
          case Some(account) =>
            Future(blocking(SqlSyncRead.probe(config, last, resolveHost, isBlocked, caps, account)))
              .map[Answer](_ => Passed)
              .recover {
                case SqlSyncRefusal(message)        => Refused(message)
                case SqlReadLimitException(message) => Unreadable(message)
                case _: SqlTlsRefusedException      => Unreadable(SqlTls.RefusedMessage)
                case SqlRowsBusyException(message)  => Unreadable(message)
                case NonFatal(other)                => Unreadable(SqlSyncRead.failureMessage(other))
              }
              .transform { outcome => account.settle(); outcome }
        }.transform { outcome => hold.close(); outcome }
    }
  }
}
