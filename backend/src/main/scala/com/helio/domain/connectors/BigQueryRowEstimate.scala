package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import spray.json._

/** HEL-2211: the heap one BigQuery result row will hold, computed from the RAW wire row (`{f:[{v}]}`) BEFORE the row is built, so a row that would
 *  pass the read's limit is refused without being built. An upper bound of `RestRowEstimate.bytes` of the built row (a spec checks it over
 *  generated shapes; `measurements.md` compares it with measured retained heap).
 *
 *  A row costs `SqlRowOverheadBytes` plus, for EVERY schema field (a missing cell still becomes a null entry), the value and key prices of
 *  `SourceReadLimits.restRowBytes` and the content of its cell. A scalar is 2 B per raw character (a timestamp at least 32 characters, since a
 *  short epoch becomes an ISO text). A record or repeated column is kept as JSON text, so its content is 2 B per character of an upper bound of
 *  that text, which can be many times the wire size (sub-field names repeat per element). A value `BigQueryTypes` passes through as it is (an
 *  array in a plain column, an object in a non-record column, a number or boolean) is priced by the `RestRowEstimate` walk. */
object BigQueryRowEstimate {

  private val FieldBytes     = 152L + 36L  // the value and key prices of `restRowBytes`
  private val SchemaFieldBytes = 200L
  /** Characters added to every printed scalar: a number can print a few characters longer than its raw text, a timestamp becomes ISO text. */
  private val ScalarSlack    = 32L
  /** A short epoch becomes an ISO text of 20 to 27 characters, so a timestamp is priced at least this long. */
  private val MinTimestampChars = 32L

  /** The estimate of one raw row under `fields`. */
  def rowBytes(fields: Vector[BqField], raw: JsValue): Long = {
    val cells = raw match {
      case o: JsObject => o.fields.get("f").collect { case JsArray(c) => c }.getOrElse(Vector.empty)
      case _           => Vector.empty
    }
    var total = SourceReadLimits.SqlRowOverheadBytes
    var i     = 0
    while (i < fields.length) {
      val f = fields(i)
      total += FieldBytes + (if (i < cells.length) content(f, valueOf(cells(i))) else 0L)
      i += 1
    }
    total
  }

  /** The estimate of a result schema: 200 B per field at any depth, plus 2 B per character of its name, type and mode. */
  def schemaBytes(fields: Vector[BqField]): Long =
    fields.iterator.map(f => SchemaFieldBytes + 2L * (f.name.length + f.tpe.length + f.mode.length) + schemaBytes(f.fields)).sum

  private def valueOf(cell: JsValue): JsValue = cell match {
    case o: JsObject => o.fields.getOrElse("v", JsNull)
    case _           => JsNull
  }

  private def content(f: BqField, v: JsValue): Long = v match {
    case JsNull => 0L
    case _ if f.repeated || f.nested => 2L * textBound(f, v, ignoreRepeated = false)
    case JsString(s) => 2L * (if (f.tpe.equalsIgnoreCase("TIMESTAMP")) math.max(s.length.toLong, MinTimestampChars) else s.length.toLong)
    case other       => RestRowEstimate.bytes(Seq(other)) // an array, an object, a number or a boolean passed through as it is
  }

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
