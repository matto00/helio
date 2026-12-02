package com.helio.domain.connectors

import java.sql.{Connection, SQLException}
import scala.util.Try

/** HEL-547 (folds in HEL-534's read-only piece): every guarded query runs inside a transaction the SERVER enforces as
 *  read-only, so a write that gets past every lexical check (a side-effecting function in a SELECT, a driver or lexer
 *  disagreement) is refused by the database itself with SQLSTATE 25006.
 *
 *  Verified against the real drivers (see evidence/live-readonly-txn-verification.txt): pgjdbc `setReadOnly(true)` with
 *  autocommit off makes the driver send `BEGIN READ ONLY`; Connector/J executes `set session transaction read only`
 *  (`readOnlyPropagatesToServer`, default true). Not stopped by it, and left to the lexer guard and least-privilege
 *  roles: PostgreSQL `COPY ... TO file`, mysql `SELECT ... INTO OUTFILE`. */
object SqlReadOnlyTxn {

  /** Call before any statement of the unit of work (the driver refuses setReadOnly mid-transaction). */
  def begin(conn: Connection, dialect: String): Unit = { // RED STUB: dialect ignored
    conn.setAutoCommit(false)
    conn.setReadOnly(true)
  }

  /** Roll back whatever the read-only transaction holds; never throws. */
  def end(conn: Connection): Unit = {
    Try(conn.rollback())
    ()
  }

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
