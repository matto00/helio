package com.helio.domain.connectors

import org.apache.pekko.util.ByteString

/** HEL-1012 D11: a bounded, streaming count of the JSON values (scalars, objects, arrays) in a response body, run BEFORE the body is
 *  decoded and parsed, so an opt-in (raised body limit) read is refused on its value count instead of after the parsed document is
 *  already on the heap. No `String` is decoded and no AST is built: the bytes are read through one fixed 8 KiB buffer, so the extra
 *  memory is O(1) whatever the body size, and the scan stops as soon as the count passes the budget.
 *
 *  An object key is not a value. A string is only counted once the next significant byte shows it is not followed by `:`. The scan
 *  does not validate the JSON (a malformed body fails later, in the parser, exactly as before). */
private[connectors] object JsonValueScan {

  private val BufferSize = 8192

  /** HEL-1961: the values and the object keys one scan found. */
  final case class Counts(values: Long, keys: Long)

  /** The number of JSON values in `body`, or `stopAbove + 1` as soon as the count exceeds `stopAbove`. */
  def count(body: ByteString, stopAbove: Long): Long = scan(body, stopAbove).values

  /** [[count]] plus the number of object keys (one pass, same buffer; `stopAbove` bounds the VALUE count only). */
  def scan(body: ByteString, stopAbove: Long): Counts = {
    val buf        = new Array[Byte](BufferSize)
    val it         = body.iterator
    var values     = 0L
    var keys       = 0L
    var inString   = false
    var escaped    = false
    var pendingStr = false // a string just closed; a following ':' makes it a key, anything else a value
    var inToken    = false // inside a number / true / false / null
    while (it.hasNext && values <= stopAbove) {
      val n = math.min(BufferSize, it.len)
      it.getBytes(buf, 0, n)
      var i = 0
      while (i < n && values <= stopAbove) {
        val b = (buf(i) & 0xff).toChar
        if (inString) {
          if (escaped) escaped = false
          else if (b == '\\') escaped = true
          else if (b == '"') { inString = false; pendingStr = true }
        } else if (b == ' ' || b == '\n' || b == '\r' || b == '\t') {
          inToken = false
        } else {
          if (pendingStr) { if (b != ':') values += 1 else keys += 1; pendingStr = false }
          b match {
            case '"'                           => inString = true; inToken = false
            case '{' | '['                     => values += 1; inToken = false
            case '}' | ']' | ',' | ':'         => inToken = false
            case _ =>
              if (!inToken) { values += 1; inToken = true }
          }
        }
        i += 1
      }
    }
    if (pendingStr && values <= stopAbove) values += 1
    Counts(values, keys)
  }
}
