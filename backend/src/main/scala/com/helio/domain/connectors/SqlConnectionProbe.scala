package com.helio.domain.connectors

import org.slf4j.LoggerFactory

import java.sql.Connection
import scala.concurrent.duration._

/** HEL-547 D7: the shared SQL connection probe. Guard the configured query, connect, re-check it in the session's
 *  actual escape mode, then run `SELECT 1` and require a row; never the configured query. Generic over `() => Connection`
 *  so a future JDBC dialect connector reuses it unchanged.
 *
 *  HEL-2264: one deadline covers the connect and the query (`caps.connectLimit`, or the one already running on this thread).
 *
 *  Every failure is a curated message: the guard's, an egress/config refusal (non-sensitive, verbatim) or
 *  `SQL connection failed`. The cause is logged server-side only; no password, raw driver text or query is returned. */
object SqlConnectionProbe {

  private val log = LoggerFactory.getLogger(getClass)

  val ConnectionFailedMessage = "SQL connection failed"

  def test(query: String, dialect: String, openConnection: () => Connection, caps: SqlReadCaps = SqlReadCaps.default): Either[String, Unit] =
    ReadOnlySqlGuard.check(query, dialect).flatMap { _ =>
      val deadline = SqlConnectDeadline.current.getOrElse(SqlConnectDeadline(caps.connectLimit))
      def left     = Some((deadline.leftNanos max 0L).nanos)
      SqlDriverCall.attempt {
        val conn = SqlConnectDeadline.run(deadline)(openConnection())
        try SqlOpenConnection.step(conn, left)(probe(conn, query, dialect))
        finally {
          // Running out of time here keeps the test's answer, as a driver error here does.
          SqlOpenConnection.cleanup(conn, left) { SqlReadOnlyTxn.end(conn); SqlDriverCall.close(conn) }
          ()
        }
      }.toEither.left.map {
        case SqlEgressRefusedException(msg) =>
          log.warn(s"SQL connection refused by egress guard: $msg")
          msg
        case SqlConfigRefusedException(msg) =>
          log.warn(s"SQL connection refused: $msg")
          msg
        case _: SqlTlsRefusedException =>
          log.warn("SQL connection refused: the server did not pass TLS verification")
          SqlTls.RefusedMessage
        case SqlQueryRefusedException(msg) =>
          log.warn(s"SQL connection test refused: $msg")
          msg
        case e: SqlConnectDeadlineException =>
          log.warn(s"SQL connection stopped at its deadline (${e.limit})")
          ConnectionFailedMessage
        case e: SqlStepLimitException =>
          log.warn(s"SQL connection stopped at its step limit (${e.limit})")
          ConnectionFailedMessage
        case e =>
          log.error("SQL connection failed", e)
          ConnectionFailedMessage
      }.flatMap(identity)
    }

  private def probe(conn: Connection, query: String, dialect: String): Either[String, Unit] =
    SqlDriverSendCheck.check(conn, query, dialect, SqlSessionModeReader.read(conn, dialect)).map { _ =>
      // The probe also enters the read-only transaction, so a connection test fails exactly where execute would.
      SqlReadOnlyTxn.begin(conn, dialect)
      // HEL-2264: no query timeout; the step bounds it, and a driver timeout would open a cancel connection past the total.
      val stmt = conn.prepareStatement("SELECT 1")
      try {
        val rs = stmt.executeQuery()
        require(rs.next(), "probe returned no row")
      } finally stmt.close()
    }
}
