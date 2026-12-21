package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import spray.json.{JsObject, JsValue}

/** HEL-2211: the rows one BigQuery read holds. Every page is converted as it arrives and only the converted rows are kept. Before a row (or the
 *  schema) is built, its estimate (`BigQueryRowEstimate`) is checked against `budgetBytes`, the read's total limit, and then charged to the
 *  read's rows `account` (non-waiting, as the SQL and REST reads do), so the shared pool sees the memory while pages arrive. A refusal is the
 *  `Left` message and nothing more is built.
 *
 *  `close()` drops the rows and refuses any later `add`; each row takes the lock on its own, so `close` never waits for a whole page.
 *  `account` may be `null` (a read that is not charged to a pool, such as a test of the limit alone). */
private[connectors] final class BigQueryHeldRows(account: RowsAccount, budgetBytes: Long, want: Int) {

  private val lock                    = new Object
  private var fields: Vector[BqField] = Vector.empty
  private var schemaSet               = false
  private var rows                    = Vector.empty[JsValue]
  private var counted                 = 0L
  private var closed                  = false

  def hasSchema: Boolean = lock.synchronized(schemaSet)
  def size: Int          = lock.synchronized(rows.size)
  def schema: Vector[BqField] = lock.synchronized(fields)
  def snapshot: Vector[JsValue] = lock.synchronized(rows)

  /** Takes the result schema once: counts its estimate, then runs the same-hash refusal (whose sets are the larger allocation, so it stays before
   *  any row is built). A later call is a no-op. */
  def useSchema(found: Vector[BqField]): Either[String, Unit] = lock.synchronized {
    if (closed) Left(ReadReservations.ClosedMessage)
    else if (schemaSet) Right(())
    else
      take(BigQueryRowEstimate.schemaBytes(found)).flatMap { _ =>
        BigQueryTypes.sameHashRefusal(found).toLeft(()).map { _ => fields = found; schemaSet = true }
      }
  }

  /** Keeps the rows of one page, up to `want` in all. A row that arrives before any schema fails the read, never a silent `{}`. */
  def add(raw: Vector[JsValue]): Either[String, Unit] = {
    val it = raw.iterator
    var result: Either[String, Unit] = Right(())
    while (result.isRight && it.hasNext && size < want) result = addOne(it.next())
    result
  }

  private def addOne(rawRow: JsValue): Either[String, Unit] = lock.synchronized {
    if (closed) Left(ReadReservations.ClosedMessage)
    else if (!schemaSet) Left(BigQueryHeldRows.NoSchemaMessage)
    else
      take(BigQueryRowEstimate.rowBytes(fields, rawRow)).map { _ =>
        val built: JsObject = BigQueryTypes.row(fields, rawRow)
        rows = rows :+ built
      }
  }

  /** Budget first (refusal beats busy, as in the SQL read), then the account. */
  private def take(bytes: Long): Either[String, Unit] =
    if (counted + bytes > budgetBytes) Left(SourceReadLimits.BigQueryTotalMessage)
    else if (account != null && !account.charge(bytes)) Left(SourceReadLimits.SourceRowsBusyMessage)
    else { counted += bytes; Right(()) }

  /** Drops the rows and refuses everything after. Idempotent. */
  def close(): Unit = lock.synchronized { closed = true; rows = Vector.empty }
}

private[connectors] object BigQueryHeldRows {
  val NoSchemaMessage: String = "BigQuery returned rows without a schema"
}
