package com.helio.domain.connectors

import org.apache.pekko.util.ByteString

import java.security.SecureRandom

/** HEL-1012 D11: a bounded, streaming count of the JSON values (scalars, objects, arrays) in a response body, run BEFORE the body is
 *  decoded and parsed, so an opt-in (raised body limit) read is refused on its value count instead of after the parsed document is
 *  already on the heap. No `String` is decoded and no AST is built: the bytes are read through one fixed 8 KiB buffer, so the extra
 *  memory is O(1) whatever the body size, and the scan stops as soon as the count passes the budget.
 *
 *  An object key is not a value. A string is only counted once the next significant byte shows it is not followed by `:`. The scan
 *  does not validate the JSON (a malformed body fails later, in the parser, exactly as before). */
private[helio] object JsonValueScan {

  private val BufferSize = 8192

  /** HEL-1961: the values and the object keys one scan found. */
  final case class Counts(values: Long, keys: Long)

  /** The number of JSON values in `body`, or `stopAbove + 1` as soon as the count exceeds `stopAbove`. */
  def count(body: ByteString, stopAbove: Long): Long = scan(body, stopAbove).values

  /** [[Counts]] plus the keys of the widest single object (HEL-2215 b1c80b): the column count over a wide single object builds one entry per key. */
  final case class WideCounts(values: Long, keys: Long, widestObject: Long, distinctKeys: Long = 0L) {
    def counts: Counts = Counts(values, keys)

    /** The key count the column count is priced at (HEL-2215 D9): `JsonFlattener.detectColumns` builds one entry per DISTINCT key among all the objects at one level
     *  (an array of rows is one level) and keeps the entries of every level it is inside of while it recurses, so up to all the levels' entries are live at once:
     *  the larger of the widest single object and the distinct keys summed over every nesting depth (an upper bound of what is held at once, which can only over-state). */
    def width: Long = math.max(widestObject, distinctKeys)
  }

  /** HEL-2215 D9 rounds 2 and 3: the distinct (depth, key) pairs are counted in a bit set sized to the body (a key takes at least 4 bytes, so a body of N bytes holds
   *  at most N / 4 keys; the set is the next power of two at or above N bits, between 2^16 and 2^23 bits, 1 MiB at most). A key is hashed with SipHash-2-4 under a
   *  random key drawn once per process, so a sender cannot pick keys that land on one bit (an unkeyed hash could be collided offline, which understated the count).
   *  A pair whose bit is already set is taken as seen; the bits set are corrected for collisions (linear counting) at the end. */
  private val MinSeenBits = 1 << 16
  private val MaxSeenBits = 1 << 23

  private[connectors] def seenBitsFor(bodyBytes: Long): Int =
    if (bodyBytes >= MaxSeenBits) MaxSeenBits
    else math.max(MinSeenBits, java.lang.Integer.highestOneBit(math.max(1L, bodyBytes).toInt - 1) << 1)

  /** The process's SipHash key: never logged, never fixed, so the keys of one process cannot be predicted from another's. */
  private lazy val ProcessKey: (Long, Long) = { val r = new SecureRandom(); (r.nextLong(), r.nextLong()) }

  /** The count of distinct keys a bit set of `bits` bits with `set` bits set stands for (linear counting, capped so a full set stays finite). */
  private[connectors] def correctedDistinct(raw: Long, set: Long, bits: Int): Long =
    if (set <= 0L) raw
    else {
      val load = math.min(set.toDouble / bits, 0.99)
      math.max(raw, math.round(raw * (-math.log(1.0 - load) * bits / set)))
    }

  /** The nesting levels whose key counts are kept apart; a body nested deeper shares the last slot, which can only over-state a width. */
  private val DepthSlots = 64

  /** [[count]] plus the number of object keys (one pass, same buffer; `stopAbove` bounds the VALUE count only). */
  def scan(body: ByteString, stopAbove: Long): Counts = scanWide(body, stopAbove).counts

  /** [[scan]] plus the key count of the widest single object (a fixed array of [[DepthSlots]] counters, so O(1) memory whatever the nesting). */
  def scanWide(body: ByteString, stopAbove: Long): WideCounts = scanWide(body, stopAbove, ProcessKey._1, ProcessKey._2)

  /** [[scanWide]] under an explicit SipHash key (a spec fixes it; production always uses the process key). */
  private[connectors] def scanWide(body: ByteString, stopAbove: Long, k0: Long, k1: Long): WideCounts = {
    val buf        = new Array[Byte](BufferSize)
    val slots      = new Array[Long](DepthSlots)
    val seenBits   = seenBitsFor(body.length.toLong)
    val seenMask   = seenBits - 1
    val seen       = new Array[Long](seenBits / 64)
    val sip        = new SipHash24(k0, k1)
    var distinct   = 0L // (depth, key) pairs whose bit was not yet set (before the collision correction)
    var seenSet    = 0L
    var depth      = 0
    var widest     = 0L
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
          sip.update(b.toInt)
          if (escaped) escaped = false
          else if (b == '\\') escaped = true
          else if (b == '"') { inString = false; pendingStr = true }
        } else if (b == ' ' || b == '\n' || b == '\r' || b == '\t') {
          inToken = false
        } else {
          if (pendingStr) {
            if (b != ':') values += 1
            else {
              keys += 1
              if (depth > 0) {
                val s = math.min(depth, DepthSlots) - 1
                slots(s) += 1; if (slots(s) > widest) widest = slots(s)
                val bit = ((sip.finish() ^ (s + 1) * 0x9e3779b97f4a7c15L) & seenMask).toInt // the depth moves the key to its own bit
                if ((seen(bit >>> 6) & (1L << (bit & 63))) == 0L) { seen(bit >>> 6) |= 1L << (bit & 63); seenSet += 1; distinct += 1 }
              }
            }
            pendingStr = false
          }
          b match {
            case '"'                           => inString = true; inToken = false; sip.reset()
            case '{' | '['                     => values += 1; inToken = false; depth += 1; if (depth <= DepthSlots) slots(depth - 1) = 0L
            case '}' | ']'                     => inToken = false; if (depth > 0) depth -= 1
            case ',' | ':'                     => inToken = false
            case _ =>
              if (!inToken) { values += 1; inToken = true }
          }
        }
        i += 1
      }
    }
    if (pendingStr && values <= stopAbove) values += 1
    WideCounts(values, keys, widest, correctedDistinct(distinct, seenSet, seenBits))
  }
}
