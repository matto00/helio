package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import spray.json._

/** HEL-1987 D2/D12.2: the kept-rows estimate of JSON rows (a REST page's extracted rows, a dataset's row arrays), counted from the rows
 *  themselves: rows, JSON values (containers included), object keys and string characters, priced by `SourceReadLimits.restRowBytes`. */
object RestRowEstimate {

  private final class Counts { var values = 0L; var keys = 0L; var chars = 0L }

  private def count(v: JsValue, c: Counts): Unit = v match {
    case JsString(s) => c.values += 1; c.chars += s.length
    case JsObject(f) => c.values += 1; f.foreach { case (_, x) => c.keys += 1; count(x, c) }
    case JsArray(e)  => c.values += 1; e.foreach(count(_, c))
    case _           => c.values += 1
  }

  def bytes(rows: Iterable[JsValue]): Long = {
    val t = tally(rows)
    SourceReadLimits.restRowBytes(t.rows, t.values, t.keys, t.chars)
  }

  /** HEL-583: the counts behind [[bytes]], so the estimate of a null-filled union can be taken before it is built. */
  final case class Tally(rows: Long, values: Long, keys: Long, chars: Long) {
    def +(o: Tally): Tally = Tally(rows + o.rows, values + o.values, keys + o.keys, chars + o.chars)
  }

  def tally(rows: Iterable[JsValue]): Tally = {
    val c = new Counts
    var n = 0L
    rows.foreach { r => n += 1; count(r, c) }
    Tally(n, c.values, c.keys, c.chars)
  }
}
