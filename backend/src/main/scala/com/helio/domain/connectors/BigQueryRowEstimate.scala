package com.helio.domain.connectors

import spray.json._

/** HEL-2211, refitted by HEL-2218: the heap one BigQuery result row will hold, computed from the RAW wire row (`{f:[{v}]}`) BEFORE the row is built,
 *  so a row that would pass the read's limit is refused without being built.
 *
 *  The price follows the heap the built row was measured to retain (`BigQueryReadHeapSpec`, `measurements.md`), times [[HeapMargin]]: a row is
 *  [[RowBase]] plus, for EVERY schema field (a missing cell still becomes a null entry), a [[FieldEntry]] and the heap of its cell.
 *  - null and boolean: nothing more (a null, `true` and `false` are shared instances);
 *  - a string, and any scalar kept as text (a timestamp's ISO text is priced at least [[MinTimestampChars]] characters): [[StringBase]] (the
 *    `JsString` and the `String`) plus the character array, 16 bytes of header and the characters at one byte each when every character is
 *    <= U+00FF (a compact Latin-1 string) and two otherwise, rounded up to 8;
 *  - INT64, FLOAT64, NUMERIC, BIGNUMERIC: a `JsNumber`, [[NumberBase]] when it fits a long and [[BigNumberBase]] plus a byte a digit above that;
 *    a value that does not parse is kept as its text, so the dearer of the two is the price;
 *  - a record or repeated column is kept as JSON text: the string rule over an upper bound of that text's characters at two bytes each, which can
 *    be many times the wire size (sub-field names repeat per element);
 *  - a value passed through as it is (an array in a plain column, an object in a non-record column, a number or boolean) is priced by the
 *    `RestRowEstimate` walk, as before.
 *  A row's price is rounded up. A spec guards the margin over every measured shape (`BigQueryRowEstimateMarginSpec`). */
object BigQueryRowEstimate {

  /** The margin over the measured heap, never lowered (owner ruling): every measured shape is priced at least this times its retained heap. */
  val HeapMargin: Double = 1.10

  // The constants are the measured per-object sizes (compressed oops) with a cushion of a few bytes each, so a JVM's rounding cannot flicker the guard.
  // The row, field, string and number prices are shared with the Snowflake read (HEL-542), which builds the same objects.
  private[connectors] val RowBase    = 118L // the row's `JsObject` and its `VectorMap`
  private[connectors] val FieldEntry = 74L  // one `name -> value` entry of the row's map, the key string being shared with the schema
  private val StringBase     = 40L  // a `JsString` (16) and the `String` it holds (24)
  private val ArrayHeader    = 16L  // the character array's header
  /** A long text's array is priced one byte in 64 above its characters: the long-text reading sits within 0.1% of one byte a character, so the
   *  margin alone would leave that shape no cushion. Below 64 characters it adds nothing. */
  private val LongTextSlackDivisor = 64L
  private val NumberBase     = 81L  // a `JsNumber` of a `BigDecimal` that fits a long
  private val BigNumberBase  = 150L // a `JsNumber` of a `BigDecimal` with more digits (a `BigInteger` and its magnitude)
  private val LongDigits     = 18   // the digits a `BigDecimal` keeps in a long
  private val SchemaFieldBytes = 200L
  /** Characters added to every printed scalar: a number can print a few characters longer than its raw text, a timestamp becomes ISO text. */
  private val ScalarSlack    = 32L
  /** A short epoch becomes an ISO text of 20 to 27 characters, so a timestamp is priced at least this long. */
  private val MinTimestampChars = 32L

  private val NumberTypes = Set("INT64", "INTEGER", "FLOAT64", "FLOAT", "NUMERIC", "BIGNUMERIC")
  private val BoolTypes   = Set("BOOL", "BOOLEAN")

  private def align8(n: Long): Long = (n + 7L) / 8L * 8L

  /** The estimate of one raw row under `fields`. */
  def rowBytes(fields: Vector[BqField], raw: JsValue): Long = {
    val cells = raw match {
      case o: JsObject => o.fields.get("f").collect { case JsArray(c) => c }.getOrElse(Vector.empty)
      case _           => Vector.empty
    }
    var heap = RowBase
    var i    = 0
    while (i < fields.length) {
      heap += FieldEntry + (if (i < cells.length) content(fields(i), valueOf(cells(i))) else 0L)
      i += 1
    }
    math.ceil(HeapMargin * heap).toLong
  }

  /** The estimate of a result schema: 200 B per field at any depth, plus 2 B per character of its name, type and mode. */
  def schemaBytes(fields: Vector[BqField]): Long =
    fields.iterator.map(f => SchemaFieldBytes + 2L * (f.name.length + f.tpe.length + f.mode.length) + schemaBytes(f.fields)).sum

  private def valueOf(cell: JsValue): JsValue = cell match {
    case o: JsObject => o.fields.getOrElse("v", JsNull)
    case _           => JsNull
  }

  /** The heap of a string of `chars` characters: the objects plus the array, a byte a character (Latin-1) or two. */
  private[connectors] def stringHeap(chars: Long, bytesPerChar: Long): Long = StringBase + align8(ArrayHeader + chars * bytesPerChar + chars / LongTextSlackDivisor)

  /** 1 when every character is <= U+00FF (the JVM keeps such a string as one byte a character), else 2. */
  private[connectors] def width(s: String): Long = {
    var i      = 0
    var result = 1L
    while (result == 1L && i < s.length) { if (s.charAt(i) > 'ÿ') result = 2L; i += 1 }
    result
  }

  private def content(f: BqField, v: JsValue): Long = v match {
    case JsNull => 0L
    case _ if f.repeated || f.nested => stringHeap(textBound(f, v, ignoreRepeated = false), 2L)
    case JsString(s) =>
      val upper = f.tpe.toUpperCase
      if (BoolTypes.contains(upper)) 0L
      else if (upper == "TIMESTAMP") stringHeap(math.max(s.length.toLong, MinTimestampChars), width(s))
      else if (NumberTypes.contains(upper)) math.max(numberHeap(s.length), stringHeap(s.length.toLong, width(s)))
      else stringHeap(s.length.toLong, width(s))
    case other => RestRowEstimate.bytes(Seq(other)) // an array, an object, a number or a boolean passed through as it is
  }

  private[connectors] def numberHeap(chars: Int): Long = if (chars <= LongDigits) NumberBase else BigNumberBase + chars

  /** An upper bound of the characters of the JSON text `BigQueryTypes.cellValue` prints for this cell: mirrors `BigQueryTypes.natural`. */
  private def textBound(f: BqField, v: JsValue, ignoreRepeated: Boolean): Long = v match {
    case JsNull => 4L
    case JsArray(items) if f.repeated && !ignoreRepeated =>
      2L + items.iterator.map(i => textBound(f, valueOf(i), ignoreRepeated = true) + 1L).sum
    case o: JsObject if f.nested =>
      val cells = o.fields.get("f").collect { case JsArray(c) => c }.getOrElse(Vector.empty)
      2L + f.fields.iterator.zip(cells.iterator).map { case (sub, c) => escaped(sub.name) + 4L + textBound(sub, valueOf(c), ignoreRepeated = false) }.sum
    case JsString(raw) => escaped(raw) + 2L + ScalarSlack
    case other         => printed(other)
  }

  /** The length of `s` as JSON string content: a control character takes 6, a quote or backslash 2, any other character 1. */
  private def escaped(s: String): Long = {
    var n = 0L
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      n += (if (c < ' ') 6L else if (c == '"' || c == '\\') 2L else 1L)
      i += 1
    }
    n
  }

  /** An upper bound of the printed length of a JSON value passed through unchanged. */
  private def printed(v: JsValue): Long = v match {
    case JsString(s) => escaped(s) + 2L
    case JsNumber(n) => n.precision.toLong + ScalarSlack
    case JsObject(m) => 2L + m.iterator.map { case (k, x) => escaped(k) + 4L + printed(x) }.sum
    case JsArray(e)  => 2L + e.iterator.map(x => printed(x) + 1L).sum
    case _           => 8L
  }
}
