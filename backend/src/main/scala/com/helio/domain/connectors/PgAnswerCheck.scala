package com.helio.domain.connectors

import java.io.IOException
import java.sql.SQLException
import scala.collection.mutable

/** HEL-2346: the check of one connection's answers: the sizes each message states, before the driver reads it. Bytes are walked as they
 *  arrive, whatever their split. A size that does not hold throws an `IOException`, never a timeout or a TLS failure. */
private[connectors] final class PgAnswerCheck(limits: PgAnswerLimits, requests: PgAnswerRequests, held: PgAnswerHeld) {

  import PgAnswerCheck._

  private val counts = new PgAnswerCounts(limits)

  private var state  = TypeByte
  private var kind   = 0 // type byte of the current message
  private var field  = 0 // a size or a count being gathered
  private var need   = 0
  private var left   = 0 // bytes of the current message still to come
  private var ofRead = false // the current message answers a read's own statement
  private var replaced = false // the driver takes a fetch's rows before it asks for the ready-for-query
  private var walked = 0

  private var cellLeft  = 0
  private var cellSize  = 0
  private var cellsLeft = 0
  private var column    = 0
  private var ascii     = false // the current cell is long enough to be looked through, and ASCII so far

  private var content: PgContent = _
  private val described          = mutable.ArrayBuffer.empty[Int]

  private def totals: PgAnswerTotals = if (ofRead) limits.read else limits.other

  /** Notices and notifications are not handed over: Helio reads neither. */
  private def dropped: Boolean = kind == 'N' || kind == 'A'

  /** A statement of a read opens. */
  def newStatement(): Unit = {
    counts.newStatement()
    replaced = false
  }

  /** Where the last [[walk]] stopped. Short of its end when a ready-for-query is held back for the driver's next read. */
  def stoppedAt: Int = walked

  /** Walks `bytes(from until end)`, moving what follows a dropped message forward; returns the end of what to hand over.
   *
   *  After a fetch's rows, the ready-for-query is handed over only when the driver asks for more: by then it has put the new rows in the
   *  place of the earlier ones, which stop being counted once that message has passed whole. */
  def walk(bytes: Array[Byte], from: Int, end: Int): Int = {
    var i        = from
    var kept     = from
    var heldBack = false
    while (i < end && !heldBack) {
      if (replaced && state == TypeByte && bytes(i) == 'Z' && kept > from) heldBack = true
      else {
        val taken = step(bytes, i, end)
        if (!dropped) {
          if (kept != i) System.arraycopy(bytes, i, bytes, kept, taken)
          kept += taken
        }
        i += taken
      }
    }
    walked = i
    kept
  }

  private def step(bytes: Array[Byte], from: Int, end: Int): Int = state match {
    case TypeByte => begin(bytes(from) & 0xff); 1
    case Body =>
      val taken = math.min(end - from, left)
      left -= taken
      body(bytes, from, taken)
      if (left == 0) finish()
      taken
    case CellBody =>
      val taken = math.min(end - from, cellLeft)
      cellLeft -= taken
      left -= taken
      if (ascii) ascii = allAscii(bytes, from, from + taken)
      if (cellLeft == 0) {
        held.cell(cellSize, ascii)
        nextCell()
      }
      taken
    case gathering =>
      var taken = 0
      while (need > 0 && from + taken < end) {
        field = field << 8 | (bytes(from + taken) & 0xff)
        need -= 1
        taken += 1
      }
      if (need == 0) {
        if (gathering == Length) header(field)
        else if (gathering == Columns) columns(field)
        else cell(field)
      }
      taken
  }

  private def gather(next: Int, bytes: Int): Unit = {
    state = next
    field = 0
    need = bytes
  }

  private def begin(typeByte: Int): Unit = {
    kind = typeByte
    if (requests.loggedIn && !requests.awaiting && kind != 'S' && kind != 'N' && kind != 'A' && kind != 'E') refuse("a message nothing asked for")
    ofRead = requests.current match {
      case PgRequest.Main | PgRequest.Fetch   => true
      case PgRequest.Lookup | PgRequest.Other => false
    }
    gather(Length, 4)
  }

  private def header(size: Int): Unit = {
    if (size < 4) refuse("a size below its own")
    left = size - 4
    content = null
    if (dropped) {
      state = if (left == 0) TypeByte else Body
    } else if (kind == 'D') {
      if (left < 2) refuse("a row with no column count")
      gather(Columns, 2)
    } else {
      val most = if (kind == 'v') math.min(totals.messageBytes, limits.negotiationBytes) else totals.messageBytes
      if (size > most) refuse("a message over its limit")
      held.message(size)
      val cost = price(size)
      keep(cost)
      if (kind == 'T') held.description(cost)
      contentRule(size)
      if (left == 0) finish() else state = Body
    }
  }

  private def price(size: Int): Long = kind match {
    case 'C' | 'T' => PgAnswerLimits.KeptStatedBytes + PgAnswerLimits.KeptPerByte * size
    case 'E'       => PgAnswerLimits.KeptStatedBytes + PgAnswerLimits.KeptErrorPerByte * size
    case _         => PgAnswerLimits.KeptOtherBytes
  }

  private def contentRule(size: Int): Unit = {
    def read(rule: PgContent => Unit): Unit = {
      content = new PgContent
      rule(content)
    }
    def sized(ok: Boolean): Unit = if (!ok) refuse("a size its type does not have")
    kind match {
      case 'S' => read(_.setting(name => setting(name, size)))
      case 'T' => described.clear(); read(_.rowDescription(describedColumn))
      case 't' => read(_.parameterDescription())
      case 'R' => read(_.authentication())
      case 'v' => read(_.negotiation())
      case '1' | '2' | '3' | 'n' | 's' | 'I' => sized(size == 4)
      case 'Z' => sized(size == 5)
      case 'C' => sized(size >= 5)
      case 'K' => sized(size >= 8)
      case 'G' | 'H' | 'W' => refuse("a copy reply")
      case _   => () // by its stated size alone
    }
  }

  private def body(bytes: Array[Byte], from: Int, count: Int): Unit =
    if (content != null) {
      var i = from
      while (i < from + count) {
        if (!content.accept(bytes(i) & 0xff)) refuse("content that ends before its stated size")
        i += 1
      }
      if (content.complete && !content.openEnded && left > 0) refuse("content that ends before its stated size")
    } else if (kind == 'E') {
      var i = from
      while (i < from + count) {
        if (bytes(i) == 0) {
          keep(PgAnswerLimits.KeptErrorPartBytes)
        }
        i += 1
      }
    }

  private def finish(): Unit = {
    if (content != null && !content.complete) refuse("content that ends after its stated size")
    content = null
    state = TypeByte
    if (!dropped) held.messageDone()
    kind match {
      case 'Z' => ready()
      case 's' =>
        counts.pausedPortal()
        taken()
      case 'C' => taken()
      case 'T' => if (requests.current == PgRequest.Main) requests.describedColumns(described.toArray)
      case _   => ()
    }
  }

  private def taken(): Unit = if (requests.current == PgRequest.Fetch) replaced = true

  private def ready(): Unit = {
    // Only now has the driver dropped the last row of the earlier batch: it reads the whole message first.
    if (ofRead) {
      held.batchTaken(replaced)
      replaced = false
    }
    held.answered(requests.current == PgRequest.Lookup)
    if (requests.loggedIn) requests.answered() else requests.loginDone()
    counts.ready(ofRead)
  }

  private def columns(count: Int): Unit = {
    left -= 2
    if (left < 4 * count) refuse("a row that does not add up")
    val cells = left - 4 * count // the driver's own count of a batch: the cells' bytes
    if (!counts.row(totals, cells, count)) refuseBatch()
    held.row(cells + PgAnswerLimits.rowCost(count))
    cellsLeft = count
    column = 0
    nextCell()
  }

  private def nextCell(): Unit =
    if (cellsLeft > 0) gather(CellSize, 4)
    else {
      if (left != 0) refuse("a row that does not add up")
      held.rowEnded()
      state = TypeByte
    }

  private def cell(size: Int): Unit = {
    left -= 4
    cellsLeft -= 1
    if (size < -1 || size > left - 4 * cellsLeft) refuse("a cell that does not fit its row")
    if (ofRead && size > requests.longestCell(column)) refuse("a cell longer than its type allows")
    column += 1
    if (size > 0) {
      cellSize = size
      cellLeft = size
      ascii = size > limits.asciiMarkBytes
      state = CellBody
    } else nextCell()
  }

  private def allAscii(bytes: Array[Byte], from: Int, end: Int): Boolean = {
    var i = from
    while (i < end && bytes(i) >= 0) i += 1
    i == end
  }

  private def describedColumn(oid: Int, format: Int): Unit = {
    if (format != 0 && !PgColumnTypes.mayBeBinary(oid)) refuse("a binary column of a type read as text")
    keep(PgAnswerLimits.KeptColumnBytes)
    held.description(PgAnswerLimits.KeptColumnBytes)
    if (ofRead && !PgColumnTypes.isBuiltIn(oid)) held.unknownType()
    described += PgColumnTypes.longestCell(oid)
    ()
  }

  private def keep(bytes: Long): Unit = {
    if (!counts.keep(ofRead, totals, bytes)) refuse("kept messages over their limit")
    held.keep(bytes)
  }

  private def setting(name: String, size: Long): Unit = {
    if (!counts.setting(name, size)) refuse("settings over their limit")
    held.setting(counts.settingsTotal)
  }
}

private[connectors] object PgAnswerCheck {

  private val TypeByte = 0
  private val Length   = 1
  private val Body     = 2
  private val Columns  = 3
  private val CellSize = 4
  private val CellBody = 5

  private def refuse(what: String): Nothing = throw new IOException(s"PostgreSQL answer refused: $what")

  /** The fetch limit: the SQL state and the words [[SqlRowReader]] maps to the curated message. */
  private def refuseBatch(): Nothing =
    throw new IOException("PostgreSQL answer refused: a batch over its limit",
      new SQLException("Result set exceeded maxResultBuffer limit", "08S01"))
}
