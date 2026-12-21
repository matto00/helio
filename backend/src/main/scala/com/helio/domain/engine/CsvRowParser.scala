package com.helio.domain.engine

import PipelineRowJson.Row
import java.nio.charset.StandardCharsets
import scala.collection.mutable

/** The CSV loader the run path reads rows with, moved verbatim out of `EngineFileParseOps` (HEL-578) so the object-format
 *  parse layer reads CSV bytes exactly as a pipeline run does. Inline minimal parser to avoid an extra dep. */
object CsvRowParser {

  def loadCsvRowsFromBytes(bytes: Array[Byte]): Seq[Row] = {
    val content = new String(bytes, StandardCharsets.UTF_8)
    val lines   = content.linesIterator.toVector
    if (lines.isEmpty) return Seq.empty
    val headers = parseCsvLine(lines.head)
    // HEL-1408: a blank cell (empty, quoted-empty, or whitespace-only) is null, missing trailing
    // cells pad with null, and a blank/whitespace-only line is skipped. Non-blank cells are NOT
    // trimmed. Inference/preview read raw strings and are untouched.
    lines.tail.filter(_.trim.nonEmpty).map { line =>
      val values = parseCsvLine(line)
      val padded = values.map(v => if (v.trim.isEmpty) null else v).padTo(headers.size, null: String)
      headers.zip(padded).map { case (h, v) => h -> v.asInstanceOf[Any] }.toMap
    }
  }

  def parseCsvLine(line: String, maxCells: Int = Int.MaxValue): Vector[String] = {
    val buf     = mutable.ArrayBuffer.empty[String]
    val sb      = new StringBuilder
    var inQuote = false
    var i       = 0
    while (i < line.length) {
      val c = line(i)
      if (inQuote) {
        if (c == '"') {
          if (i + 1 < line.length && line(i + 1) == '"') {
            sb += '"'; i += 2
          } else {
            inQuote = false; i += 1
          }
        } else {
          sb += c; i += 1
        }
      } else {
        if (c == '"') {
          inQuote = true; i += 1
        } else if (c == ',') {
          buf += sb.toString; sb.clear(); i += 1
        } else {
          sb += c; i += 1
        }
      }
    }
    buf += sb.toString
    buf.toVector
  }
}
