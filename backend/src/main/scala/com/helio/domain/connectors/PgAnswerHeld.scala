package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits

import java.io.IOException

/** HEL-2346: what the driver holds for one connection, from the sizes its answers state. While a read's account is attached, what is above
 *  the read's reserve is charged to it, without waiting, before the bytes that raise it are handed to the driver. Used on the connection's
 *  thread only.
 *
 *  Rows: `cur` is the answer arriving, `old` what the driver still holds from earlier ones. `text` is the row being turned into strings.
 *  `settings`, the read `buffer`, the ids of types the driver does not know and the rows of its last lookups stay with the connection. */
private[connectors] final class PgAnswerHeld(limits: PgAnswerLimits) {

  private var old       = 0L
  private var cur       = 0L
  private var kept      = 0L
  private var text      = 0L
  private var batchText = 0L // the largest row of the answer arriving, as text
  private var rowText    = 0L // the strings of the row arriving
  private var rowPassing = 0L // the most that turning one of its cells takes beside them
  private var answer    = 0L // the rows and description of the answer arriving

  private var settings = 0L
  private var ids      = 0L
  private var largest  = 0L // the largest message the read buffer has held
  private var doubling = 0L // the buffer the driver still holds while it makes a larger one
  private val lookups  = new Array[Long](PgAnswerHeld.LookupStatements)
  private var lookupAt = 0

  private var account: RowsAccount = _
  private var reserve              = 0L
  private var ceiling              = 0L
  private var charged              = 0L
  private var noRoom               = false

  /** A read was refused because the rows pool had no room. */
  def outOfRoom: Boolean = noRoom

  /** Starts charging `to` what is held above `reserveBytes`. `ceilingBytes` bounds what the row being turned into text may add. */
  def attach(to: RowsAccount, reserveBytes: Long, ceilingBytes: Long): Unit = {
    newStatement()
    account = to
    reserve = reserveBytes
    ceiling = ceilingBytes
    charged = 0
    noRoom = false
    to.setAside(reserveBytes)
    changed()
  }

  /** The result and the statement are closed: everything above the reserve goes back. */
  def detach(): Unit =
    if (account != null) {
      account.holdBeyond(0)
      account.setAside(0)
      account = null
      charged = 0
    }

  private def newStatement(): Unit = {
    old = 0
    cur = 0
    kept = 0
    text = 0
    batchText = 0
    rowText = 0
    rowPassing = 0
    answer = 0
  }

  private def buffer: Long = {
    var size = 8192L
    while (size <= largest + 2048) size *= 2
    math.max(size, limits.leastBufferBytes)
  }

  /** What the connection keeps between reads. */
  def lasting: Long = buffer + settings + ids + lookups.sum

  /** What is held now: the text of the row being built only as far as the ceiling allows. */
  def held: Long = {
    val fixed = old + cur + kept + lasting + doubling + limits.numberBytes
    fixed + math.max(0L, math.min(text, ceiling - fixed))
  }

  private def changed(): Unit =
    if (account != null) {
      val beyond = math.max(0L, held - reserve)
      if (beyond != charged) {
        if (!account.holdBeyond(beyond)) {
          noRoom = true
          throw new IOException("PostgreSQL answer refused: no room", SqlRowsBusyException(SourceReadLimits.SourceRowsBusyMessage))
        }
        charged = beyond
      }
    }

  /** The driver sends a request. The rows it has are not replaced yet; before it asks for more, the last row was turned into text. */
  def sent(request: PgRequest): Unit = {
    old += cur
    cur = 0
    if (request == PgRequest.Fetch) text = 0
    changed()
  }

  def row(bytes: Long): Unit = {
    cur += bytes
    answer += bytes
    changed()
  }

  /** A cell of the row arriving has passed; `ascii` only when every byte of it was seen to be. */
  def cell(bytes: Long, ascii: Boolean): Unit = {
    val (string, passing) = PgAnswerHeld.asText(bytes, ascii)
    rowText += string
    rowPassing = math.max(rowPassing, passing)
  }

  /** The row arriving is complete. */
  def rowEnded(): Unit = {
    batchText = math.max(batchText, rowText + rowPassing)
    rowText = 0
    rowPassing = 0
  }

  def keep(bytes: Long): Unit = {
    kept += bytes
    changed()
  }

  def description(bytes: Long): Unit = answer += bytes

  def unknownType(): Unit = {
    ids += PgAnswerLimits.TypeIdBytes
    changed()
  }

  def setting(total: Long): Unit = {
    settings = total
    changed()
  }

  /** A message of `size` is about to arrive: the buffer may grow, holding the smaller one meanwhile. */
  def message(size: Long): Unit =
    if (size > largest) {
      val before = buffer
      largest = size
      if (buffer > before) doubling = before
      changed()
    }

  def messageDone(): Unit =
    if (doubling != 0) {
      doubling = 0
      changed()
    }

  /** The ready-for-query of a read's own answer has passed whole. `replaced`: the driver has taken the answer's rows in place of the
   *  earlier ones. The row it turns into text next is counted in the same step. */
  def batchTaken(replaced: Boolean): Unit = {
    if (replaced) old = 0
    text = math.max(text, batchText)
    changed()
  }

  /** An answer has ended. The driver keeps what its last lookups returned. */
  def answered(lookup: Boolean): Unit = {
    if (lookup) {
      lookups(lookupAt) = answer
      lookupAt = (lookupAt + 1) % lookups.length
      changed()
    }
    answer = 0
    batchText = 0
  }
}

private[connectors] object PgAnswerHeld {

  /** The driver has this many statements of its own for looking types up, each keeping its last result. */
  val LookupStatements = 8

  /** What turning a cell into text costs: the string that stays while the row is built, and what is held only while this cell is turned.
   *  An ASCII cell's string has one byte a character and needs no copy on the way. */
  def asText(cellBytes: Long, ascii: Boolean): (Long, Long) = if (ascii) (cellBytes, 0L) else (2 * cellBytes, 3 * cellBytes)
}
