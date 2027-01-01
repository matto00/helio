package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import spray.json.{JsNumber, JsString, JsValue}

/** HEL-2279: what a sync keeps beside the rows it reads, and until the write ends. Each is charged to the read's budget and the
 *  rows pool BEFORE it is kept, so a sync too large for them is refused before anything is written. */
object SqlSyncCharge {

  /** The most text of one payload of several rows; a longer row has a payload to itself. */
  val PayloadTextBytes: Long = 2L * 1024 * 1024

  /** What the write holds for a moment beside the kept rows and their texts: one payload's buffers at a time. */
  val WriteBytes: Long = 32L * 1024 * 1024

  private val CursorObjectBytes = 200L
  private val NumberChars       = 24L // the longest text a row's number is written as
  private val NumberTextBytes   = 64L // the text a number keeps once it has been written

  /** A kept cursor value, from its cell as the database sent it. */
  def cursorValue(cell: Array[Byte]): Long = CursorObjectBytes + (if (cell == null) 0L else cell.length.toLong)

  private def isWide(s: String): Boolean = {
    var i = 0
    while (i < s.length && s.charAt(i) < 256) i += 1
    i < s.length
  }

  /** The two texts a kept row is written into: its own, and its part of its payload's. Counted from the row, without writing
   *  either. A string takes one byte a character, or two once one character is outside Latin-1; another row of the same payload
   *  can make the payload's text the wide one. A row longer than `payloadChars` is a payload by itself, and every buffer its
   *  payload is built through has its size. */
  def rowTexts(row: Map[String, JsValue], payloadChars: Long): Long = {
    var chars   = 2L // {}
    var numbers = 0L
    var width   = 1L
    def quoted(s: String): Long = {
      if (width == 1L && isWide(s)) width = 2L
      SourceReadLimits.jsonCountedLength(s) + 2L
    }
    row.foreachEntry { (name, value) =>
      chars += quoted(name) + 2L // the colon and the comma
      value match {
        case JsString(s) => chars += quoted(s)
        case _: JsNumber => numbers += 1; chars += NumberChars
        case _           => chars += 5L // null, true, false
      }
    }
    val texts = if (chars <= payloadChars) (width + 2L) * chars else 6L * width * chars
    texts + NumberTextBytes * numbers
  }
}
