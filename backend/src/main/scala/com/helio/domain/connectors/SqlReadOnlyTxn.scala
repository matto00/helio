package com.helio.domain.connectors

import org.slf4j.LoggerFactory

import java.sql.{Connection, SQLException}
import scala.util.{Failure, Success, Try}

/** HEL-547 (folds in HEL-534's read-only piece): every guarded query runs inside a transaction the SERVER enforces as
 *  read-only, so a write that gets past every lexical check (a side-effecting function in a SELECT, a driver or lexer
 *  disagreement) is refused by the database itself with SQLSTATE 25006.
 *
 *  pgjdbc: `setReadOnly(true)` with autocommit off makes the driver send `BEGIN READ ONLY` (verified live, evidence/
 *  live-readonly-txn-verification.txt). Connector/J: `setReadOnly(true)` sends `set session transaction read only` ONLY when
 *  it parses the server version as >= 5.6.5, and a MariaDB 10.x server announces `5.5.5-10.x.y-MariaDB`, which it parses as
 *  5.5.5, so on those servers the driver call alone leaves the session read-write (reproduced by the cycle-9 evaluator).
 *  So on mysql this object issues `SET SESSION TRANSACTION READ ONLY` itself and then reads the server-side flag
 *  (`@@SESSION.transaction_read_only`, falling back to `tx_read_only` on MariaDB before 11.1), failing closed with a fixed
 *  message if either step fails or the flag is not 1.
 *
 *  Not stopped by it, and left to the lexer guard and least-privilege roles: PostgreSQL `COPY ... TO file`, mysql
 *  `SELECT ... INTO OUTFILE`, and a mysql `CALL` of a procedure with its own transaction control (`COMMIT; START
 *  TRANSACTION READ WRITE; ...` writes anyway; HEL-1943: the lexer guard refuses `CALL` on mysql). */
object SqlReadOnlyTxn {

  private val log = LoggerFactory.getLogger(getClass)

  /** Call before any statement of the unit of work (the driver refuses setReadOnly mid-transaction). */
  def begin(conn: Connection, dialect: String): Unit = {
    conn.setAutoCommit(false)
    conn.setReadOnly(true)
    if (dialect == "mysql") enforceMysql(conn)
  }

  private def enforceMysql(conn: Connection): Unit = {
    val enforced = Try {
      val st = conn.createStatement()
      try st.execute("SET SESSION TRANSACTION READ ONLY")
      finally st.close()
      readFlag(conn, "transaction_read_only").orElse(readFlag(conn, "tx_read_only")).contains("1")
    }
    enforced match {
      case Success(true) => ()
      case Success(false) =>
        log.error("mysql session is not read-only after SET SESSION TRANSACTION READ ONLY; refusing to run the query")
        throw SqlQueryRefusedException(ReadOnlySqlGuard.ReadOnlyNotEnforcedMessage)
      case Failure(e) =>
        log.error("could not place the mysql session in a read-only transaction; refusing to run the query", e)
        throw SqlQueryRefusedException(ReadOnlySqlGuard.ReadOnlyNotEnforcedMessage)
    }
  }

  private def readFlag(conn: Connection, variable: String): Option[String] =
    Try {
      val st = conn.createStatement()
      try {
        val rs = st.executeQuery(s"SELECT @@SESSION.$variable")
        if (rs.next()) Option(rs.getString(1)).map(_.trim) else None
      } finally st.close()
    }.toOption.flatten

  /** Roll back whatever the read-only transaction holds; never throws. False after a driver error: the connection must not be
   *  reused. Any other refusal of the rollback (autocommit still on, when a query was refused before [[begin]]) stays ignored. */
  def end(conn: Connection): Boolean = !SqlDriverCall.cleanup(conn.rollback())

  /** True when the database refused a write because the transaction is read-only (SQLSTATE 25006: pg
   *  read_only_sql_transaction, MariaDB/MySQL error 1792), anywhere in the exception's cause or next chain. */
  def isViolation(e: Throwable): Boolean = {
    def sqlStates(t: Throwable, depth: Int): Boolean =
      depth < 20 && t != null && (t match {
        case s: SQLException => s.getSQLState == "25006" || sqlStates(s.getNextException, depth + 1) || sqlStates(s.getCause, depth + 1)
        case other           => sqlStates(other.getCause, depth + 1)
      })
    sqlStates(e, 0)
  }
}
