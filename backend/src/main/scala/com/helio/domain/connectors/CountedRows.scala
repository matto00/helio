package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import spray.json.JsValue

/** The rows one warehouse read holds (HEL-2211, extracted from `BigQueryHeldRows` for HEL-542): every piece is priced, checked against the read's
 *  total `budgetBytes` and then charged to the read's rows `account` (non-waiting, as the SQL and REST reads do) BEFORE it is kept, so the shared
 *  pool sees the memory while the reply arrives. `overBudgetMessage` is the reader's own refusal text.
 *
 *  `close()` drops the rows and refuses anything later. `account` may be `null` (a read charged to no pool, such as a test of the limit alone). */
private[connectors] class CountedRows(account: RowsAccount, budgetBytes: Long, overBudgetMessage: String) {

  protected val lock         = new Object
  private var rows           = Vector.empty[JsValue]
  private var counted        = 0L
  private var closed         = false

  def size: Int                 = lock.synchronized(rows.size)
  def snapshot: Vector[JsValue] = lock.synchronized(rows)
  /** The bytes priced and charged and still held: only [[release]] takes any back. */
  def countedBytes: Long = lock.synchronized(counted)

  protected def isClosed: Boolean = lock.synchronized(closed)

  /** Budget first (refusal beats busy, as in the SQL read), then the account. */
  protected def take(bytes: Long): Either[String, Unit] = lock.synchronized {
    if (closed) Left(ReadReservations.ClosedMessage)
    else if (counted + bytes > budgetBytes) Left(overBudgetMessage)
    else if (account != null && !account.charge(bytes)) Left(SourceReadLimits.SourceRowsBusyMessage)
    else { counted += bytes; Right(()) }
  }

  /** Takes back bytes this read charged for something it has dropped. */
  protected def release(bytes: Long): Unit = lock.synchronized {
    if (!closed) {
      counted = math.max(0L, counted - bytes)
      if (account != null) account.refund(bytes)
    }
  }

  protected def keep(row: JsValue): Unit = lock.synchronized { if (!closed) rows = rows :+ row }

  /** Drops the rows and refuses everything after. Idempotent. */
  def close(): Unit = lock.synchronized { closed = true; rows = Vector.empty }
}
