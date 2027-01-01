package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

/** HEL-2346: the most one kind of answer may state. `messageBytes` is one message that is not a row; the other three are totals:
 *  cell bytes and row cost since the last ready-for-query, and the cost of kept messages. */
final case class PgAnswerTotals(messageBytes: Long, batchBytes: Long, rowCostBytes: Long, keptBytes: Long)

/** HEL-2346: the limits [[PgAnswerStream]] checks a PostgreSQL source's answers against. `read` applies to the answers of a read's own
 *  statement, `other` to everything else (login, the resets of a pooled connection, the driver's own lookups, the connection test).
 *
 *  For what is counted as held: `numberBytes` is what converting one number cell may take, `leastBufferBytes` the size the driver's read
 *  buffer reaches in any read of rows, `keptBetweenBytes` the most a connection may keep and still be pooled. `heldCeilingBytes` bounds
 *  what the row being turned into text may add; unset, it is the rows pool less what one read may keep beyond its reserve. A cell longer
 *  than `asciiMarkBytes` is looked through as it passes: one that is ASCII throughout costs less to turn into text. */
final case class PgAnswerLimits(
    read: PgAnswerTotals,
    other: PgAnswerTotals,
    settingsBytes: Long = PgAnswerLimits.SettingsBytes,
    negotiationBytes: Long = PgAnswerLimits.NegotiationBytes,
    numberBytes: Long = PgAnswerLimits.NumberBytes,
    leastBufferBytes: Long = PgAnswerLimits.LeastBufferBytes,
    keptBetweenBytes: Long = PgAnswerLimits.KeptBetweenBytes,
    heldCeilingBytes: Option[Long] = None,
    asciiMarkBytes: Long = PgAnswerLimits.AsciiMarkBytes
)

object PgAnswerLimits {

  private val KiB = 1024L
  private val MiB = 1024L * KiB

  val ReadMessageBytes: Long  = MiB
  val OtherMessageBytes: Long = 256 * KiB
  val NegotiationBytes: Long  = 4 * KiB
  val OtherBatchBytes: Long   = MiB
  val OtherRows: Int          = 16
  val ReadKeptBytes: Long     = 4 * MiB
  val OtherKeptBytes: Long    = MiB
  val SettingsBytes: Long     = MiB

  /** The most columns PostgreSQL puts in one result. */
  val MaxColumns: Int = 1664

  // The weights are at least what the driver holds (PgAnswerWeightsSpec measures them).
  val RowBytes: Long          = 64L
  val ColumnBytes: Long       = 28L
  val KeptStatedBytes: Long   = 4096L // a command result or a row description: this + 4 x its size
  val KeptPerByte: Long       = 4L
  val KeptErrorPerByte: Long  = 10L
  val KeptErrorPartBytes: Long = 224L
  val KeptColumnBytes: Long   = 112L
  val KeptOtherBytes: Long    = 64L
  val SettingBytes: Long      = 512L // + 4 x its size
  val SettingPerByte: Long    = 4L

  val NumberBytes: Long      = 3 * MiB
  val LeastBufferBytes: Long = 256 * KiB
  val KeptBetweenBytes: Long = 640 * KiB
  val TypeIdBytes: Long      = 72L // one column of a type the driver does not know itself
  val AsciiMarkBytes: Long   = MiB

  def rowCost(columns: Int): Long = RowBytes + ColumnBytes * columns

  private def most(rows: Int): Long = rows * rowCost(MaxColumns)

  /** The limits of a connection opened with `caps`. A read with a smaller fetch limit than the production one (a spec's) has the two
   *  fixed figures and the ASCII mark smaller in the same proportion. */
  def of(caps: SqlReadCaps): PgAnswerLimits = {
    val share = math.min(1.0, caps.fetchBufferBytes.toDouble / SourceReadLimits.SqlFetchBufferBytes)
    PgAnswerLimits(
      read = PgAnswerTotals(ReadMessageBytes, caps.fetchBufferBytes, most(caps.fetchRows), ReadKeptBytes),
      other = PgAnswerTotals(OtherMessageBytes, OtherBatchBytes, most(OtherRows), OtherKeptBytes),
      numberBytes = (NumberBytes * share).toLong,
      leastBufferBytes = (LeastBufferBytes * share).toLong,
      asciiMarkBytes = (AsciiMarkBytes * share).toLong
    )
  }
}
