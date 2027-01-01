package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig
import spray.json._

import java.sql.Connection
import scala.concurrent.{ExecutionContext, Future, blocking}

/** The claimed read of [[SqlConnectorDriver]], split out of it unchanged. */
private[connectors] object SqlClaimedRead {

  /** The one query path of the unpooled and pooled reads: only how a connection is acquired and released (`withConn`)
   *  differs. HEL-547 D6: re-checks the stored query (preview, refresh, inferSchema, fetch, pipeline runs all come here), in
   *  the default mode before connecting and in the session's actual mode after, before it is prepared. */
  def runGuarded(config: SqlSourceConfig, maxRows: Int, caps: SqlReadCaps, rows: RowsHold, claimSource: SqlRowsClaim)(
      withConn: (Connection => Seq[Map[String, JsValue]]) => Seq[Map[String, JsValue]]
  )(implicit ec: ExecutionContext): Future[Either[Throwable, Seq[Map[String, JsValue]]]] =
    // HEL-2122: the stored-query guard decides BEFORE any claim, so a refused query never waits for (or takes) the rows pool.
    SqlQueryGate.refusal(config) match {
      case Some(e) => Future.successful(Left(e))
      case None    => claimedRead(config, maxRows, caps, rows, claimSource)(withConn)
    }

  private def claimedRead(config: SqlSourceConfig, maxRows: Int, caps: SqlReadCaps, rows: RowsHold, claimSource: SqlRowsClaim)(
      withConn: (Connection => Seq[Map[String, JsValue]]) => Seq[Map[String, JsValue]]
  )(implicit ec: ExecutionContext): Future[Either[Throwable, Seq[Map[String, JsValue]]]] = {
    // HEL-1987 D2/C1: the claim is the only waiting acquisition, taken BEFORE the connection (a waiting read holds none), outside the blocking body.
    val own     = rows == null
    // HEL-2000 D2: a direct read's own request-bound unit takes its pool and budget from the caller's [[SqlRowsClaim]] (default: the shared pool, 10 s).
    val unit    = if (own) claimSource.newUnit() else rows
    val reserve = caps.driverReserve(config.dialect)
    val claim   = SourceReadLimits.sqlClaimBytes(maxRows, reserve, caps.budgetBytes)
    // D4a: inside a run's group the read starts once the free share covers its whole claim (or it is the only root running).
    unit.claimAndOpen(claim).flatMap {
      case None =>
        if (own) unit.close()
        Future.successful(Left(SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage)))
      // HEL-2346: the reserve is held from before the connection opens (PostgreSQL only); a root of a run may start with less than its claim.
      case Some(acct) if config.dialect == "postgresql" && !acct.raiseTo(reserve) =>
        acct.settle()
        if (own) unit.close()
        Future.successful(Left(SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage)))
      case Some(acct) =>
        Future {
          blocking {
            SqlDriverCall.attempt {
              withConn(conn => queryRows(conn, config, maxRows, caps, acct))
            }.toEither
          }
        }.transform { r => acct.settle(); if (own) unit.close(); r }
    }
  }

  private def queryRows(conn: Connection, config: SqlSourceConfig, maxRows: Int, caps: SqlReadCaps, acct: RowsAccount): Seq[Map[String, JsValue]] = {
    // HEL-2264: the session setup is one step; the query after it has the reader's own deadline.
    SqlOpenConnection.step(conn) {
      SqlDriverSendCheck
        .check(conn, config.query, config.dialect, SqlSessionModeReader.read(conn, config.dialect))
        .left.foreach(msg => throw SqlQueryRefusedException(msg))
      // Defence in depth: the database itself refuses a write (e.g. a side-effecting function) in this transaction.
      SqlReadOnlyTxn.begin(conn, config.dialect)
    }
    PgAnswerStatement.around(conn, acct, caps)(SqlRowReader.read(conn, config, maxRows, caps, acct))
  }
}
