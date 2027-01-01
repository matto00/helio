package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig
import org.postgresql.PGResultSetMetaData
import org.postgresql.core.Field.{BINARY_FORMAT => BinaryFormat}
import spray.json._

import java.nio.charset.StandardCharsets.US_ASCII
import java.sql.{Connection, PreparedStatement, ResultSet, ResultSetMetaData, SQLException, Types}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.{Executors, ScheduledExecutorService, TimeUnit}
import scala.collection.mutable

/** HEL-1963 design D5: a SQL read refused by one of its limits (the driver fetch limit or the per-read budget). `curated` is the message built
 *  from `SourceReadLimits`; it carries no value, query fragment or driver text. */
final case class SqlReadLimitException(curated: String) extends RuntimeException(curated)

/** HEL-1987 D3: a SQL read whose rows no longer fit the per-instance rows pool (its claim, then a non-waiting grow). Its message is the curated
 *  `SourceRowsBusyMessage`; the connection is aborted and discarded like a limit refusal's, and the route answers 503 with `Retry-After`. */
final case class SqlRowsBusyException(curated: String) extends RuntimeException(curated)

/** HEL-1963 design D2a: the whole-read deadline passed. NOT a limit refusal: it maps to the generic "SQL execution failed", exactly as a
 *  timed-out read did before, and the connection it ran on is discarded. */
final case class SqlReadDeadlineException(seconds: Long) extends RuntimeException(s"SQL read deadline of $seconds s exceeded")

/** The row loop of every SQL read (design D2, D2a, D3, D4, D5).
 *
 *  - It streams: a PostgreSQL fetch of `caps.fetchRows` rows (the driver holds at most `maxResultBuffer` bytes of one batch) and Connector/J's
 *    row-by-row mode on mysql.
 *  - It keeps a running estimate of the heap of the rows kept, and of what its caller keeps of them ([[SqlRowReader.Hooks]]), and refuses at
 *    once, BEFORE appending the row that would pass the budget.
 *  - One whole-read deadline: a scheduled abort ends a read blocked inside a fetch, a per-row check ends one that keeps receiving rows. Both go
 *    through the same RUNNING to TIMED_OUT compare-and-set, and a read that finishes first wins the other way (FINISHED), so a read never both
 *    succeeds and has its connection aborted.
 *  - On any refusal or deadline the connection is aborted BEFORE the result is closed (a Connector/J streaming `close()` drains the rest of the
 *    result), and the exception tells the pool to discard the connection. */
private[connectors] object SqlRowReader {

  private val Running  = 0
  private val Finished = 1
  private val TimedOut = 2

  // HEL-2279: a number from a database is checked for size before it is converted. A whole number has at most 20 characters; the
  // text of a mysql `DECIMAL` or `BIGINT UNSIGNED` at most 255, the widest `ZEROFILL`.
  private val MaxWholeNumberChars = 20
  private val MaxMysqlNumberBytes = 255

  private def unreadableNumber = new SQLException("number out of range")

  private def isWholeNumber(cell: Array[Byte]): Boolean = {
    var i = if (cell.length > 0 && (cell(0) == '-' || cell(0) == '+')) 1 else 0
    if (cell.length > MaxWholeNumberChars || i == cell.length) false
    else {
      while (i < cell.length && cell(i) >= '0' && cell(i) <= '9') i += 1
      i == cell.length
    }
  }

  /** A sign, digits and one point, which is all a mysql `DECIMAL` is written with. */
  private def isDecimal(cell: Array[Byte]): Boolean = {
    var i      = if (cell.length > 0 && (cell(0) == '-' || cell(0) == '+')) 1 else 0
    var digits = 0
    var points = 0
    while (i < cell.length && ((cell(i) >= '0' && cell(i) <= '9') || cell(i) == '.')) {
      if (cell(i) == '.') points += 1 else digits += 1
      i += 1
    }
    i == cell.length && digits > 0 && points <= 1
  }

  /** For a PostgreSQL column the driver reads with `getLong`. A cell in binary form can hold any bytes, so one that is not plain
   *  digits is judged by the text the driver makes of it. */
  private def checkWholeNumber(rs: ResultSet, column: Int): Unit = {
    val cell = rs.getBytes(column)
    if (cell != null && !isWholeNumber(cell) && !isWholeNumber(rs.getString(column).getBytes(US_ASCII))) throw unreadableNumber
  }

  /** False only where the driver says the column arrives in binary form, which has a fixed width. */
  private def inTextForm(meta: ResultSetMetaData, column: Int): Boolean = meta match {
    case pg: PGResultSetMetaData => pg.getFormat(column) != BinaryFormat
    case _                       => true
  }

  /** One daemon thread per JVM runs every read's deadline task; the task only flips a flag and aborts a connection. */
  private val deadlines: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r =>
    val t = new Thread(r, "sql-read-deadline"); t.setDaemon(true); t
  }

  /** HEL-2279: what a caller that wraps the query adds to a read: its parameters, a look at the result's columns before the first
   *  row, and a look at each row beside the one built from it. A caller that keeps something of its own for a row says how many
   *  bytes it takes: `price` before the row is built, `kept` for the built row. Both are charged with the row, and `row` runs only
   *  for a row that was admitted. A throw from any of them ends the read. */
  final case class Hooks(
      bind: PreparedStatement => Unit = _ => (),
      columns: ResultSetMetaData => Unit = _ => (),
      row: ResultSet => Unit = _ => (),
      price: ResultSet => Long = _ => 0L,
      kept: Map[String, JsValue] => Long = _ => 0L
  )

  def read(conn: Connection, config: SqlSourceConfig, maxRows: Int, caps: SqlReadCaps, account: RowsAccount = null,
           hooks: Hooks = Hooks()): Seq[Map[String, JsValue]] = {
    val state      = new AtomicInteger(Running)
    val aborted    = new AtomicBoolean(false)
    // HEL-2264: `kill`, not `abort` alone, which can wait for ever on a blocked TLS write.
    val abort      = () => if (aborted.compareAndSet(false, true)) SqlOpenConnection.kill(conn)
    val deadlineAt = System.nanoTime() + caps.deadline.toNanos
    val task = deadlines.schedule(
      // HEL-1987 D10: the timer thread only flips the state and hands the abort to the abort pool, so an abort that blocks cannot delay another read's deadline.
      new Runnable { override def run(): Unit = if (state.compareAndSet(Running, TimedOut)) SqlOpenConnection.onKillThread(abort()) },
      caps.deadline.toNanos, TimeUnit.NANOSECONDS)
    var stmt: PreparedStatement = null
    var rs: ResultSet           = null
    try {
      try {
        stmt = conn.prepareStatement(config.query)
        stmt.setQueryTimeout(math.max(1, math.ceil(caps.deadline.toMillis / 1000.0).toInt))
        stmt.setMaxRows(maxRows)
        stmt.setFetchSize(if (config.dialect == "mysql") SourceReadLimits.SqlMysqlStreamingFetchSize else caps.fetchRows)
        hooks.bind(stmt)
        rs = stmt.executeQuery()
        hooks.columns(rs.getMetaData)
        val reserve = caps.driverReserve(config.dialect)
        // HEL-1987 D2: the driver's batch reserve is charged before the first row, each row's estimate before the row is kept, all non-waiting.
        if (account != null && !account.charge(reserve)) throw SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage)
        val rows = loop(rs, config.dialect == "mysql", state, deadlineAt, caps, reserve, account, hooks)
        if (!state.compareAndSet(Running, Finished)) throw SqlReadDeadlineException(caps.deadline.toSeconds)
        // The read is over: the reserve is no longer held, the claim shrinks to the estimate of the kept rows.
        if (account != null) account.refund(reserve)
        rows
      } catch {
        case t: Throwable =>
          val mapped = classify(t, state.get() == TimedOut, caps)
          if (mapped ne t) abort()
          else if (t.isInstanceOf[SqlReadLimitException] || t.isInstanceOf[SqlReadDeadlineException] || t.isInstanceOf[SqlRowsBusyException]) abort()
          throw mapped
      }
    } finally {
      // The deadline stays armed through the closes: after an ordinary failure Connector/J's streaming `close()` drains the rest of the result,
      // and only the timer can then abort it. After a success the state is already FINISHED, and a deadline or a refusal has already aborted the
      // connection in the catch (a budget or packet refusal stays RUNNING until the compare-and-set below, but its abort has already happened).
      // HEL-2256: after a driver error from a close, the connection is aborted so nothing reuses it; the rows are kept.
      // HEL-2264: the two closes are one step, and one that runs out of time leaves the read's outcome as it is.
      val expired = SqlOpenConnection.cleanup(conn) {
        val resultBroken    = rs != null && SqlDriverCall.cleanup(rs.close())
        val statementBroken = stmt != null && SqlDriverCall.cleanup(stmt.close())
        if (resultBroken || statementBroken) abort()
      }
      if (expired) abort()
      state.compareAndSet(Running, Finished)
      task.cancel(false)
    }
  }

  private def loop(rs: ResultSet, mysql: Boolean, state: AtomicInteger, deadlineAt: Long, caps: SqlReadCaps, reserve: Long,
                   account: RowsAccount, hooks: Hooks): Seq[Map[String, JsValue]] = {
    val meta     = rs.getMetaData
    val colCount = meta.getColumnCount
    // HEL-2212 D5: labels that share a hash code make every row map quadratic; refused before the first row (a result with no rows too).
    if (SourceReadLimits.tooManySameHash((1 to colCount).view.map(meta.getColumnLabel)))
      throw SqlReadLimitException(SourceReadLimits.HeaderSameHashMessage)
    val rows     = mutable.ArrayBuffer.empty[Map[String, JsValue]]
    var estimate = 0L
    var charged  = 0L
    // HEL-2279: a mysql `BIGINT UNSIGNED` reaches past `Long`, and `getLong` fails the whole read on such a value.
    // The type name is asked for on mysql only: the PostgreSQL driver answers it with a query of its own.
    val unsigned =
      (1 to colCount).filter(i => mysql && meta.getColumnType(i) == Types.BIGINT && meta.getColumnTypeName(i).endsWith("UNSIGNED")).toSet
    // HEL-2279: which columns are checked before they are converted, settled once for the result.
    val decimals = (1 to colCount).filter { i =>
      mysql && (meta.getColumnType(i) == Types.DECIMAL || meta.getColumnType(i) == Types.NUMERIC)
    }.toSet
    val measured = (unsigned ++ decimals).toArray
    val wholeText = Array.tabulate(colCount + 1) { i =>
      !mysql && i > 0 && (meta.getColumnType(i) match {
        case Types.INTEGER | Types.BIGINT | Types.SMALLINT | Types.TINYINT => inTextForm(meta, i)
        case _                                                             => false
      })
    }
    while (rs.next()) {
      // Before the row's values, and `hooks.row`, which decodes the cursor column itself.
      measured.foreach { i =>
        val cell = rs.getBytes(i)
        if (cell != null && (cell.length > MaxMysqlNumberBytes || (decimals(i) && !isDecimal(cell)))) throw unreadableNumber
      }
      val priced     = hooks.price(rs)
      var valueBytes = 0L
      val row = (1 to colCount).map { i =>
        val colName = meta.getColumnLabel(i)
        val jsVal: JsValue = meta.getColumnType(i) match {
          case Types.BIGINT if unsigned(i) =>
            val v = rs.getBigDecimal(i)
            if (v == null) { valueBytes += SourceReadLimits.SqlValueOverheadBytes; JsNull }
            else if (v.precision > MaxWholeNumberChars) throw unreadableNumber
            else { valueBytes += SourceReadLimits.SqlNumberBytes; JsNumber(BigDecimal(v)) }
          case Types.INTEGER | Types.BIGINT | Types.SMALLINT | Types.TINYINT =>
            if (wholeText(i)) checkWholeNumber(rs, i)
            val v = rs.getLong(i)
            if (rs.wasNull()) { valueBytes += SourceReadLimits.SqlValueOverheadBytes; JsNull } else { valueBytes += SourceReadLimits.SqlNumberBytes; JsNumber(v) }
          case Types.FLOAT | Types.DOUBLE | Types.REAL | Types.DECIMAL | Types.NUMERIC =>
            val v = rs.getDouble(i)
            // HEL-2328: spray's `Double` form is null for NaN and infinity, which JSON cannot hold; `JsNumber(BigDecimal(v))` throws on them.
            if (rs.wasNull()) { valueBytes += SourceReadLimits.SqlValueOverheadBytes; JsNull } else { valueBytes += SourceReadLimits.SqlNumberBytes; JsNumber(v) }
          case Types.BOOLEAN | Types.BIT =>
            val v = rs.getBoolean(i)
            valueBytes += SourceReadLimits.SqlValueOverheadBytes
            if (rs.wasNull()) JsNull else JsBoolean(v)
          case _ =>
            val v = rs.getString(i)
            if (rs.wasNull()) { valueBytes += SourceReadLimits.SqlValueOverheadBytes; JsNull }
            else { valueBytes += SourceReadLimits.sqlStringBytes(v.length); JsString(v) }
        }
        colName -> jsVal
      }.toMap
      estimate += SourceReadLimits.sqlRowBytes(valueBytes) + priced + hooks.kept(row)
      if (estimate + reserve > caps.budgetBytes) throw SqlReadLimitException(SourceReadLimits.sqlBudgetMessage(caps.budgetBytes))
      // The per-read budget refusal above wins over busy. Then the row's estimate is charged to the rows pool without waiting.
      if (account != null) {
        if (!account.charge(estimate - charged)) throw SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage)
        charged = estimate
      }
      if (System.nanoTime() - deadlineAt >= 0) {
        state.compareAndSet(Running, TimedOut)
        throw SqlReadDeadlineException(caps.deadline.toSeconds)
      }
      hooks.row(rs)
      rows += row
    }
    rows.toSeq
  }

  /** What a failure becomes: a deadline whenever the state says TIMED_OUT (whatever the aborted driver threw), a limit refusal for a driver's own
   *  refusal, else the failure unchanged. */
  private def classify(t: Throwable, timedOut: Boolean, caps: SqlReadCaps): Throwable =
    if (timedOut) SqlReadDeadlineException(caps.deadline.toSeconds)
    else if (isPacketTooBig(t)) SqlReadLimitException(SourceReadLimits.sqlMysqlFetchMessage(caps.maxRowBytes))
    else if (isResultBufferRefusal(t)) SqlReadLimitException(SourceReadLimits.sqlPostgresFetchMessage(caps.fetchBufferBytes))
    else t

  private def chain(t: Throwable): Iterator[Throwable] = Iterator.iterate(t)(_.getCause).takeWhile(_ != null).take(20)

  /** Connector/J: `CJPacketTooBigException`, or the `PacketTooBigException` the JDBC layer wraps it in. */
  private def isPacketTooBig(t: Throwable): Boolean = chain(t).exists(_.getClass.getSimpleName.endsWith("PacketTooBigException"))

  /** pgjdbc: SQLSTATE `08S01` whose message names `maxResultBuffer`. A bare 08S01 is a plain communication failure and is not a refusal
   *  (task 1.2: a server-terminated connection is 57P01). */
  private def isResultBufferRefusal(t: Throwable): Boolean = chain(t).exists {
    case s: SQLException => s.getSQLState == "08S01" && Option(s.getMessage).exists(_.contains("maxResultBuffer"))
    case _               => false
  }
}
