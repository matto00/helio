package com.helio.domain.connectors

import com.helio.domain.model.{SqlSource, SqlSourceConfig}
import spray.json.JsValue

import java.net.InetAddress
import java.sql.{Connection, ResultSet, ResultSetMetaData, SQLException}
import java.time.{LocalDate, LocalDateTime, OffsetDateTime, ZoneOffset}
import scala.concurrent.duration._
import scala.util.Try

/** A refusal of a sync whose text the user is shown: it names at most the column the user picked, never a value. */
final case class SqlSyncRefusal(message: String) extends RuntimeException(message)

/** HEL-2279 D3.2: what one sync reads from the source's database, on one connection, in one read-only transaction, under one
 *  deadline over all its statements. It reads through [[SqlRowReader]], so the budgets and aborts of every SQL read apply. */
object SqlSyncRead {

  /** The rows asked for, oldest first, each with its cursor value. */
  final case class Result(column: SqlCursorColumn, rows: Vector[Map[String, JsValue]], values: Vector[SqlCursorValue])

  private val MysqlDuplicateColumn = 1060

  /** What any other failure of a read shows: the same fixed texts as every SQL read. */
  def failureMessage(failure: Throwable): String = SqlFailureMessage(failure)

  /** Blocking. `last` is the value to read on from; without one, the newest rows are read. At most `limit` rows are read. */
  def apply(
      source: SqlSource,
      last: Option[SqlCursorValue],
      limit: Int,
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      registry: SqlPoolRegistry,
      caps: SqlReadCaps,
      account: RowsAccount
  ): Result = {
    val config = source.config
    def run(conn: Connection): Result = {
      val session = prepare(conn, config)
      val column  = session.probe(last, caps, account)
      session.rows(column, last, limit, caps, account)
    }
    SqlDriverCall.attempt {
      PgAnswerStatement.holdReserve(account, caps, config.dialect)
      if (config.dialect == "postgresql")
        SqlPooledAccess.withConnection(source, resolveHost, isBlocked, registry, caps.connectLimit)(run)
      else oneOff(config, resolveHost, isBlocked, caps)(run)
    }.get
  }

  /** Blocking. Steps a and b alone, on a connection of its own: what saving an `incremental` source asks the database (D8). It
   *  fails with the refusal a sync would give; `last` is the value the source keeps, whose class the column must still have. */
  def probe(
      config: SqlSourceConfig,
      last: Option[SqlCursorValue],
      resolveHost: String => Try[Array[InetAddress]],
      isBlocked: (String, InetAddress) => Boolean,
      caps: SqlReadCaps,
      account: RowsAccount
  ): Unit =
    SqlDriverCall.attempt {
      PgAnswerStatement.holdReserve(account, caps, config.dialect)
      oneOff(config, resolveHost, isBlocked, caps) { conn =>
        prepare(conn, config).probe(last, caps, account)
        ()
      }
    }.get

  private def oneOff[T](config: SqlSourceConfig, resolveHost: String => Try[Array[InetAddress]],
                        isBlocked: (String, InetAddress) => Boolean, caps: SqlReadCaps)(body: Connection => T): T = {
    val conn = SqlConnectorDriver.connect(config, resolveHost, isBlocked, caps = caps)
    try body(conn)
    finally {
      SqlOpenConnection.cleanup(conn) { SqlReadOnlyTxn.end(conn); SqlDriverCall.close(conn) }
      ()
    }
  }

  /** The session's checks and setup, then a [[Session]] whose statements share `caps.deadline` from here on. */
  private def prepare(conn: Connection, config: SqlSourceConfig): Session =
    SqlOpenConnection.step(conn) {
      val reading = SqlSessionModeReader.read(conn, config.dialect)
      // The guard and the driver's own split judge the query as written and every wrapped form of it, in this session's mode.
      def checked(text: String): String = {
        SqlDriverSendCheck.check(conn, text, config.dialect, reading).left.foreach(msg => throw SqlQueryRefusedException(msg))
        text
      }
      checked(config.query)
      val wrapped = SqlCursorQuery.parse(config.query, config.dialect, Some(reading)).fold(msg => throw SqlSyncRefusal(msg), identity)
      // A mysql `TIMESTAMP` is a moment, but a session of a zone with a clock change writes two moments the same way.
      if (config.dialect == "mysql") {
        val statement = conn.createStatement()
        try statement.execute("SET SESSION time_zone = '+00:00'")
        finally statement.close()
      }
      SqlReadOnlyTxn.begin(conn, config.dialect)
      new Session(conn, config, wrapped, checked)
    }

  private final class Session(conn: Connection, config: SqlSourceConfig, wrapped: SqlCursorQuery, checked: String => String) {
    private val name  = config.cursorColumn.getOrElse("")
    private var endAt = Option.empty[Long]

    private def read(text: String, maxRows: Int, caps: SqlReadCaps, account: RowsAccount,
                     hooks: SqlRowReader.Hooks = SqlRowReader.Hooks()): Seq[Map[String, JsValue]] = {
      val end  = endAt.getOrElse { val at = System.nanoTime() + caps.deadline.toNanos; endAt = Some(at); at }
      val left = end - System.nanoTime()
      if (left <= 0) throw SqlReadDeadlineException(caps.deadline.toSeconds)
      val statement = config.copy(query = checked(text))
      // HEL-2346: each statement runs under the read's limits, and what its driver holds is charged to the account meanwhile.
      PgAnswerStatement.around(conn, account, caps)(
        SqlRowReader.read(conn, statement, maxRows, caps.copy(deadline = left.nanos), account, hooks))
    }

    private def labels(meta: ResultSetMetaData): Vector[String] = (1 to meta.getColumnCount).toVector.map(meta.getColumnLabel)

    private def columnAt(meta: ResultSetMetaData): (Int, SqlCursorColumn) = {
      val names = labels(meta)
      if (SqlCursorQuery.duplicateName(names)) throw SqlSyncRefusal(SqlSyncMessages.DuplicateName)
      val index = names.indexOf(name) + 1
      if (index == 0) throw SqlSyncRefusal(SqlSyncMessages.columnMissing(name))
      val column = SqlCursorColumn.at(config.dialect, meta, index)
        .getOrElse(throw SqlSyncRefusal(SqlSyncMessages.typeNotAllowed(name)))
      index -> column
    }

    /** Steps a and b: the columns and the cursor column's type, then that it is empty nowhere. */
    def probe(last: Option[SqlCursorValue], caps: SqlReadCaps, account: RowsAccount): SqlCursorColumn = {
      var found = Option.empty[SqlCursorColumn]
      try read(wrapped.probe, 1, caps, account, SqlRowReader.Hooks(columns = meta => found = Some(columnAt(meta)._2)))
      catch {
        // mysql refuses two columns of one name in any subquery, before it answers with columns.
        case e: SQLException if config.dialect == "mysql" && e.getErrorCode == MysqlDuplicateColumn =>
          throw SqlSyncRefusal(SqlSyncMessages.DuplicateName)
      }
      val column = found.getOrElse(throw SqlSyncRefusal(SqlSyncMessages.columnMissing(name)))
      if (last.exists(_.cursorClass != column.cursorClass)) throw SqlSyncRefusal(SqlSyncMessages.typeChanged(name))
      if (read(wrapped.nulls(name), 1, caps, account).nonEmpty) throw SqlSyncRefusal(SqlSyncMessages.nullValues(name))
      column
    }

    /** Step c. */
    def rows(column: SqlCursorColumn, last: Option[SqlCursorValue], limit: Int, caps: SqlReadCaps, account: RowsAccount): Result = {
      val values = Vector.newBuilder[SqlCursorValue]
      var index  = 0
      val hooks = SqlRowReader.Hooks(
        bind = statement => last.foreach(value => statement.setObject(1, value.parameter(column))),
        columns = { meta =>
          val (at, now) = columnAt(meta)
          if (now != column) throw SqlSyncRefusal(SqlSyncMessages.typeChanged(name))
          index = at
        },
        row = rs => values += value(rs, index, column),
        // The cursor value at its cell's size, and the texts the store will write of the row.
        price = rs => SqlSyncCharge.cursorValue(rs.getBytes(index)),
        kept = row => SqlSyncCharge.rowTexts(row, caps.syncPayloadChars))
      val text = if (last.isDefined) wrapped.from(name, limit) else wrapped.newest(name, limit)
      val read0 = read(text, limit, caps, account, hooks).toVector
      // The newest rows are read downward.
      if (last.isDefined) Result(column, read0, values.result()) else Result(column, read0.reverse, values.result().reverse)
    }

    private def value(rs: ResultSet, index: Int, column: SqlCursorColumn): SqlCursorValue = {
      def present[T](read: T): T =
        if (read == null) throw SqlSyncRefusal(SqlSyncMessages.nullValues(name)) else read
      def finite(found: Option[SqlCursorValue]): SqlCursorValue =
        found.getOrElse(throw SqlSyncRefusal(SqlSyncMessages.notFinite(name)))
      column.cursorClass match {
        case SqlCursorClass.Number    => finite(SqlCursorValue.parse(column.cursorClass, present(rs.getString(index))))
        case SqlCursorClass.Date      => finite(SqlCursorValue.date(present(rs.getObject(index, classOf[LocalDate]))))
        case SqlCursorClass.Timestamp => finite(SqlCursorValue.timestamp(present(rs.getObject(index, classOf[LocalDateTime]))))
        case SqlCursorClass.TimestampTz =>
          val moment =
            if (column.utcLocal) present(rs.getObject(index, classOf[LocalDateTime])).atOffset(ZoneOffset.UTC)
            else present(rs.getObject(index, classOf[OffsetDateTime]))
          finite(SqlCursorValue.timestampTz(moment))
      }
    }
  }
}
