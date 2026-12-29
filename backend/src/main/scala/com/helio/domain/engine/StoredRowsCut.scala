package com.helio.domain.engine

/** HEL-609 D6: takes rows out of a stored delivery's compact JSON array without parsing it, so the kept rows stay byte for byte. */
object StoredRowsCut {

  /** `text` without the rows whose index `keep` refuses. `text` is compact JSON as the store wrote it. */
  def apply(text: String, keep: Int => Boolean): String = {
    val out   = new java.lang.StringBuilder(text.length)
    var start = 1
    var depth = 0
    var row   = 0
    var i     = 1
    var quoted = false
    out.append('[')
    def take(end: Int): Unit = {
      if (end > start) {
        if (keep(row)) {
          if (out.length > 1) out.append(',')
          out.append(text, start, end)
        }
        row += 1
      }
      start = end + 1
    }
    val last = text.length - 1
    while (i < last) {
      val c = text.charAt(i)
      if (quoted) {
        if (c == '\\') i += 1
        else if (c == '"') quoted = false
      } else if (c == '"') quoted = true
      else if (c == '{' || c == '[') depth += 1
      else if (c == '}' || c == ']') depth -= 1
      else if (c == ',' && depth == 0) take(i)
      i += 1
    }
    take(last)
    out.append(']').toString
  }

  /** The price of the cut text: its own claim plus the share of the old price for repeated nested names, which can only have shrunk. No price
   *  stays no price (it follows the byte count). */
  def price(oldText: String, oldHeapBytes: Option[Long], newText: String): Option[Long] =
    oldHeapBytes.map(old => StoredRowsPrice.textClaim(newText) + math.max(0L, old - StoredRowsPrice.textClaim(oldText)))

  /** The key hashes of the kept rows. */
  def keys(all: Array[Byte], rows: Int, keep: Int => Boolean): Array[Byte] = {
    val out = new java.io.ByteArrayOutputStream(all.length)
    (0 until rows).foreach(i => if (keep(i)) out.write(all, i * RowKeyHash.Bytes, RowKeyHash.Bytes))
    out.toByteArray
  }
}
