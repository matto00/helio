package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.SqlSourceConfig
import spray.json._

import java.sql.{Connection, PreparedStatement, ResultSet, SQLException, Types}
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import java.util.concurrent.{Executors, ScheduledExecutorService, TimeUnit}
import scala.collection.mutable
import scala.util.Try

/** HEL-1963 design D5: a SQL read refused by one of its limits (the driver fetch limit or the per-read budget). `curated` is the message built
 *  from `SourceReadLimits`; it carries no value, query fragment or driver text. */
final case class SqlReadLimitException(curated: String) extends RuntimeException(curated)

/** HEL-1963 design D2a: the whole-read deadline passed. NOT a limit refusal: it maps to the generic "SQL execution failed", exactly as a
 *  timed-out read did before, and the connection it ran on is discarded. */
final case class SqlReadDeadlineException(seconds: Long) extends RuntimeException(s"SQL read deadline of $seconds s exceeded")

/** The row loop of every SQL read (design D2, D2a, D3, D4, D5).
 *
 *  - It streams: a PostgreSQL fetch of `caps.fetchRows` rows (the driver holds at most `maxResultBuffer` bytes of one batch) and Connector/J's
 *    row-by-row mode on mysql.
 *  - It keeps a running estimate of the heap of the rows kept and refuses at once, BEFORE appending the row that would pass the budget.
 *  - One whole-read deadline: a scheduled abort ends a read blocked inside a fetch, a per-row check ends one that keeps receiving rows. Both go
 *    through the same RUNNING to TIMED_OUT compare-and-set, and a read that finishes first wins the other way (FINISHED), so a read never both
 *    succeeds and has its connection aborted.
 *  - On any refusal or deadline the connection is aborted BEFORE the result is closed (a Connector/J streaming `close()` drains the rest of the
 *    result), and the exception tells the pool to discard the connection. */
private[connectors] object SqlRowReader {

  private val Running  = 0
  private val Finished = 1
  private val TimedOut = 2

  /** One daemon thread per JVM runs every read's deadline task; the task only flips a flag and aborts a connection. */
  private val deadlines: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r =>
    val t = new Thread(r, "sql-read-deadline"); t.setDaemon(true); t
  }

  def read(conn: Connection, config: SqlSourceConfig, maxRows: Int, caps: SqlReadCaps): Seq[Map[String, JsValue]] = {
    val state      = new AtomicInteger(Running)
    val aborted    = new AtomicBoolean(false)
    val abort      = () => if (aborted.compareAndSet(false, true)) Try(conn.abort(_.run()))
    val deadlineAt = System.nanoTime() + caps.deadline.toNanos
    val task = deadlines.schedule(
      new Runnable { override def run(): Unit = if (state.compareAndSet(Running, TimedOut)) { abort(); () } },
      caps.deadline.toNanos, TimeUnit.NANOSECONDS)
    var stmt: PreparedStatement = null
    var rs: ResultSet           = null
    try {
      try {
        stmt = conn.prepareStatement(config.query)
        stmt.setQueryTimeout(math.max(1, math.ceil(caps.deadline.toMillis / 1000.0).toInt))
        stmt.setMaxRows(maxRows)
        stmt.setFetchSize(if (config.dialect == "mysql") SourceReadLimits.SqlMysqlStreamingFetchSize else caps.fetchRows)
        rs = stmt.executeQuery()
        val rows = loop(rs, state, deadlineAt, caps, caps.driverReserve(config.dialect))
        if (!state.compareAndSet(Running, Finished)) throw SqlReadDeadlineException(caps.deadline.toSeconds)
        rows
      } catch {
        case t: Throwable =>
          val mapped = classify(t, state.get() == TimedOut, caps)
          if (mapped ne t) abort()
          else if (t.isInstanceOf[SqlReadLimitException] || t.isInstanceOf[SqlReadDeadlineException]) abort()
          throw mapped
      }
    } finally {
      // The deadline stays armed through the closes: after an ordinary failure Connector/J's streaming `close()` drains the rest of the result,
      // and only the timer can then abort it. After a success the state is already FINISHED, and a deadline or a refusal has already aborted the
      // connection in the catch (a budget or packet refusal stays RUNNING until the compare-and-set below, but its abort has already happened).
      if (rs != null) Try(rs.close())
      if (stmt != null) Try(stmt.close())
      state.compareAndSet(Running, Finished)
      task.cancel(false)
    }
  }

  private def loop(rs: ResultSet, state: AtomicInteger, deadlineAt: Long, caps: SqlReadCaps, reserve: Long): Seq[Map[String, JsValue]] = {
    val meta     = rs.getMetaData
    val colCount = meta.getColumnCount
    val rows     = mutable.ArrayBuffer.empty[Map[String, JsValue]]
    var estimate = 0L
    while (rs.next()) {
      var valueBytes = 0L
      val row = (1 to colCount).map { i =>
        val colName = meta.getColumnLabel(i)
        val jsVal: JsValue = meta.getColumnType(i) match {
          case Types.INTEGER | Types.BIGINT | Types.SMALLINT | Types.TINYINT =>
            val v = rs.getLong(i)
            if (rs.wasNull()) { valueBytes += SourceReadLimits.SqlValueOverheadBytes; JsNull } else { valueBytes += SourceReadLimits.SqlNumberBytes; JsNumber(v) }
          case Types.FLOAT | Types.DOUBLE | Types.REAL | Types.DECIMAL | Types.NUMERIC =>
            val v = rs.getDouble(i)
            if (rs.wasNull()) { valueBytes += SourceReadLimits.SqlValueOverheadBytes; JsNull } else { valueBytes += SourceReadLimits.SqlNumberBytes; JsNumber(BigDecimal(v)) }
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
      estimate += SourceReadLimits.sqlRowBytes(valueBytes)
      if (estimate + reserve > caps.budgetBytes) throw SqlReadLimitException(SourceReadLimits.sqlBudgetMessage(caps.budgetBytes))
      if (System.nanoTime() - deadlineAt >= 0) {
        state.compareAndSet(Running, TimedOut)
        throw SqlReadDeadlineException(caps.deadline.toSeconds)
      }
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
